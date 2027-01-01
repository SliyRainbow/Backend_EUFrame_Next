package com.eypasoft.euframe.message.chat;

import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.message.chat.adapter.out.persistence.ChatMessage;
import com.eypasoft.euframe.message.chat.adapter.out.persistence.ChatMessageRepository;
import com.eypasoft.euframe.message.chat.adapter.out.persistence.JpaChatMessagePersistenceAdapter;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Synthetic real-query baseline. Timings are evidence, never wall-clock CI thresholds. */
class ChatQueryCapacityIntegrationTest {
    private static final String CONVERSATION_HISTORY_INDEX = "idx_chat_message_conversation_history";

    @Test
    void measuresConversationAggregationAndCursorHistoryWithoutLosingPeerIsolation() throws Exception {
        int rows = Integer.getInteger("capacity.rows", 10_000);
        assertThat(rows).isBetween(1000, 1_000_000);
        int peers = 100;
        long owner = 9860900;
        var source = PostgresIntegrationDatabase.dataSource();
        var jdbc = new JdbcTemplate(source);
        var factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(source);
        factory.setPackagesToScan(ChatMessage.class.getPackageName());
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.setJpaPropertyMap(Map.of(
                "hibernate.physical_naming_strategy",
                "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy",
                "hibernate.generate_statistics", "true"
        ));
        factory.afterPropertiesSet();
        try {
            jdbc.update("""
                    INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at,version,token_version)
                    SELECT ?+n,'chat-capacity-'||n,'x','USER',1,now(),now(),0,0 FROM generate_series(0,?) n
                    """, owner, peers);
            jdbc.update("""
                    INSERT INTO message.chat_message(sender_id,receiver_id,content,type,status,created_at)
                    SELECT CASE WHEN n%2=0 THEN ? ELSE ?+1+n%? END,
                           CASE WHEN n%2=0 THEN ?+1+n%? ELSE ? END,
                           'capacity message '||n,1,CASE WHEN n%3=0 THEN 2 ELSE 1 END,now()
                    FROM generate_series(1,?) n
                    """, owner, owner, peers, owner, peers, owner, rows);
            jdbc.execute("ANALYZE message.chat_message");
            jdbc.execute("VACUUM ANALYZE message.chat_conversation_summary");
            var emf = factory.getObject();
            var statistics = emf.unwrap(SessionFactory.class).getStatistics();
            var repository = new JpaRepositoryFactory(SharedEntityManagerCreator.createSharedEntityManager(emf))
                    .getRepository(ChatMessageRepository.class);
            var adapter = new JpaChatMessagePersistenceAdapter(repository, null);
            var report = new LinkedHashMap<String, Object>();
            report.put("rows", rows);
            report.put("peers", peers);
            report.put("database", jdbc.queryForObject("SHOW server_version", String.class));
            report.put("scope", "Disposable PostgreSQL, sequential warm queries, not production latency or fanout capacity");
            var conversationMs = new ArrayList<Double>();
            var historyMs = new ArrayList<Double>();
            long cursorBeforeId = 0L;
            long initialQueryCount = 0L;
            long cursorQueryCount = 0L;
            for (int iteration = 0; iteration < 5; iteration++) {
                long started = System.nanoTime();
                var conversations = repository.findRecentConversations(owner, 0, 20);
                conversationMs.add((System.nanoTime() - started) / 1_000_000.0);
                assertThat(conversations).hasSize(20);
                assertThat(conversations.stream().map(message -> message.getSenderId().equals(owner)
                        ? message.getReceiverId() : message.getSenderId()).distinct().count()).isEqualTo(20);

                statistics.clear();
                started = System.nanoTime();
                var history = adapter.history(owner, owner + 1, null, new PageWindow(0, 5));
                initialQueryCount = statistics.getPrepareStatementCount();
                cursorBeforeId = history.content().getLast().id();

                statistics.clear();
                var earlier = adapter.history(owner, owner + 1, cursorBeforeId, new PageWindow(0, 5));
                cursorQueryCount = statistics.getPrepareStatementCount();
                historyMs.add((System.nanoTime() - started) / 1_000_000.0);

                assertThat(initialQueryCount).isEqualTo(1L);
                assertThat(cursorQueryCount).isEqualTo(1L);
                assertThat(history.content()).hasSize(5);
                assertThat(history.last()).isFalse();
                assertThat(earlier.content()).hasSize(5).doesNotContainAnyElementsOf(history.content());
                assertThat(earlier.last()).isFalse();
            }
            assertThat(repository.findRecentConversations(owner, 80, 20)).hasSize(20);
            assertThat(repository.findRecentConversations(owner, 100, 20)).isEmpty();
            assertThat(adapter.history(owner + 1, owner + 2, null, new PageWindow(0, 5)).empty()).isTrue();

            var namedJdbc = new NamedParameterJdbcTemplate(source);
            var mapper = JsonMapper.builder().build();

            String conversationSql = ChatMessageRepository.class.getMethod(
                    "findRecentConversations", Long.class, long.class, int.class)
                    .getAnnotation(Query.class).value();
            JsonNode conversationPlan = explainPlan(namedJdbc, mapper, conversationSql,
                    Map.of("userId", owner, "offset", 0L, "limit", 20));
            List<JsonNode> conversationNodes = new ArrayList<>();
            collectPlanNodes(conversationPlan.get(0).path("Plan"), conversationNodes);
            assertThat(conversationNodes)
                    .anyMatch(node -> "idx_chat_conversation_summary_user_recent".equals(node.path("Index Name").asText()));
            assertThat(conversationNodes)
                    .noneMatch(node -> "Aggregate".equals(node.path("Node Type").asText()));
            assertThat(conversationNodes)
                    .noneMatch(node -> "Seq Scan".equals(node.path("Node Type").asText())
                            && "chat_message".equals(node.path("Relation Name").asText()));

            long firstUserId = Math.min(owner, owner + 1);
            long secondUserId = Math.max(owner, owner + 1);
            String initialHistorySql = ChatMessageRepository.class.getMethod(
                    "findHistorySlice", long.class, long.class, long.class, int.class)
                    .getAnnotation(Query.class).value();
            JsonNode initialHistoryPlan = explainPlan(namedJdbc, mapper, initialHistorySql,
                    Map.of("firstUserId", firstUserId, "secondUserId", secondUserId, "offset", 0L, "limit", 6));
            double initialActualRows = assertCanonicalHistoryPlan(initialHistoryPlan, 6);

            String cursorHistorySql = ChatMessageRepository.class.getMethod(
                    "findHistorySliceBefore", long.class, long.class, long.class, long.class, int.class)
                    .getAnnotation(Query.class).value();
            JsonNode cursorHistoryPlan = explainPlan(namedJdbc, mapper, cursorHistorySql,
                    Map.of("firstUserId", firstUserId, "secondUserId", secondUserId,
                            "beforeId", cursorBeforeId, "offset", 0L, "limit", 6));
            double cursorActualRows = assertCanonicalHistoryPlan(cursorHistoryPlan, 6);

            report.put("conversationMs", conversationMs);
            report.put("historyMs", historyMs);
            report.put("historyQueryCountPerRequestBaseline", 2);
            report.put("historyQueryCountPerRequest", initialQueryCount);
            report.put("cursorHistoryQueryCountPerRequest", cursorQueryCount);
            report.put("initialHistoryActualRows", initialActualRows);
            report.put("cursorHistoryActualRows", cursorActualRows);
            report.put("conversationPlan", conversationPlan);
            report.put("initialHistoryPlan", initialHistoryPlan);
            report.put("cursorHistoryPlan", cursorHistoryPlan);
            Files.createDirectories(Path.of("target"));
            mapper.writerWithDefaultPrettyPrinter()
                    .writeValue(Path.of("target", "chat-capacity-sql.json").toFile(), report);
        } finally {
            jdbc.update("DELETE FROM message.chat_message WHERE sender_id=? OR receiver_id=?", owner, owner);
            jdbc.update("DELETE FROM identity.user_account WHERE id BETWEEN ? AND ?", owner, owner + peers);
            factory.destroy();
        }
    }

    private static JsonNode explainPlan(NamedParameterJdbcTemplate jdbc, JsonMapper mapper,
                                        String sql, Map<String, Object> params) throws Exception {
        String plan = jdbc.queryForObject("EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON) " + sql, params, String.class);
        return mapper.readTree(plan);
    }

    private static double assertCanonicalHistoryPlan(JsonNode planTree, int maxExpectedRows) {
        List<JsonNode> nodes = new ArrayList<>();
        collectPlanNodes(planTree.get(0).path("Plan"), nodes);
        JsonNode indexNode = nodes.stream()
                .filter(node -> CONVERSATION_HISTORY_INDEX.equals(node.path("Index Name").asText()))
                .findFirst()
                .orElse(null);
        assertThat(indexNode)
                .as("History query must use canonical index %s", CONVERSATION_HISTORY_INDEX)
                .isNotNull();
        assertThat(nodes)
                .noneMatch(node -> "BitmapOr".equals(node.path("Node Type").asText()));
        assertThat(nodes)
                .noneMatch(node -> "Sort".equals(node.path("Node Type").asText()));
        assertThat(nodes)
                .noneMatch(node -> "Seq Scan".equals(node.path("Node Type").asText())
                        && "chat_message".equals(node.path("Relation Name").asText()));
        double actualRows = indexNode.path("Actual Rows").asDouble();
        assertThat(actualRows).isLessThanOrEqualTo(maxExpectedRows);
        return actualRows;
    }

    private static void collectPlanNodes(JsonNode node, List<JsonNode> out) {
        if (node == null || node.isMissingNode()) return;
        out.add(node);
        for (JsonNode child : node.path("Plans")) {
            collectPlanNodes(child, out);
        }
    }
}
