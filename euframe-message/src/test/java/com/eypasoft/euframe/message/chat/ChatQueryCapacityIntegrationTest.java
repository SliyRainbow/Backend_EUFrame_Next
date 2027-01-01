package com.eypasoft.euframe.message.chat;

import com.eypasoft.euframe.message.chat.adapter.out.persistence.ChatMessage;
import com.eypasoft.euframe.message.chat.adapter.out.persistence.ChatMessageRepository;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Synthetic real-query baseline. Timings are evidence, never wall-clock CI thresholds. */
class ChatQueryCapacityIntegrationTest {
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
        factory.setJpaPropertyMap(Map.of("hibernate.physical_naming_strategy",
                "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy"));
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
            var repository = new JpaRepositoryFactory(SharedEntityManagerCreator.createSharedEntityManager(factory.getObject()))
                    .getRepository(ChatMessageRepository.class);
            var report = new LinkedHashMap<String, Object>();
            report.put("rows", rows);
            report.put("peers", peers);
            report.put("database", jdbc.queryForObject("SHOW server_version", String.class));
            report.put("scope", "Disposable PostgreSQL, sequential warm queries, not production latency or fanout capacity");
            var conversationMs = new ArrayList<Double>();
            var historyMs = new ArrayList<Double>();
            for (int iteration = 0; iteration < 5; iteration++) {
                long started = System.nanoTime();
                var conversations = repository.findRecentConversations(owner, 0, 20);
                conversationMs.add((System.nanoTime() - started) / 1_000_000.0);
                assertThat(conversations).hasSize(20);
                assertThat(conversations.stream().map(message -> message.getSenderId().equals(owner)
                        ? message.getReceiverId() : message.getSenderId()).distinct().count()).isEqualTo(20);
                started = System.nanoTime();
                var history = repository.findHistoryPage(owner, owner + 1, null, PageRequest.of(0, 5));
                var earlier = repository.findHistoryPage(owner, owner + 1,
                        history.getContent().getLast().getId(), PageRequest.of(0, 5));
                historyMs.add((System.nanoTime() - started) / 1_000_000.0);
                assertThat(history.getTotalElements()).isEqualTo(rows / peers);
                assertThat(earlier.getContent()).hasSize(5).doesNotContainAnyElementsOf(history.getContent());
            }
            assertThat(repository.findRecentConversations(owner, 80, 20)).hasSize(20);
            assertThat(repository.findRecentConversations(owner, 100, 20)).isEmpty();
            assertThat(repository.findHistoryPage(owner + 1, owner + 2, null, PageRequest.of(0, 5))).isEmpty();
            String sql = ChatMessageRepository.class.getMethod("findRecentConversations", Long.class, long.class, int.class)
                    .getAnnotation(Query.class).value();
            String plan = new NamedParameterJdbcTemplate(source).queryForObject(
                    "EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON) " + sql,
                    Map.of("userId", owner, "offset", 0, "limit", 20), String.class);
            JsonNode planTree = JsonMapper.builder().build().readTree(plan);
            List<JsonNode> nodes = new ArrayList<>();
            collectPlanNodes(planTree.get(0).path("Plan"), nodes);
            assertThat(nodes)
                    .anyMatch(node -> "idx_chat_conversation_summary_user_recent".equals(node.path("Index Name").asText()));
            assertThat(nodes)
                    .noneMatch(node -> "Aggregate".equals(node.path("Node Type").asText()));
            assertThat(nodes)
                    .noneMatch(node -> "Seq Scan".equals(node.path("Node Type").asText())
                            && "chat_message".equals(node.path("Relation Name").asText()));
            report.put("conversationMs", conversationMs);
            report.put("twoHistoryPagesIncludingCountsMs", historyMs);
            report.put("conversationPlan", planTree);
            Files.createDirectories(Path.of("target"));
            JsonMapper.builder().build().writerWithDefaultPrettyPrinter()
                    .writeValue(Path.of("target", "chat-capacity-sql.json").toFile(), report);
        } finally {
            jdbc.update("DELETE FROM message.chat_message WHERE sender_id=? OR receiver_id=?", owner, owner);
            jdbc.update("DELETE FROM identity.user_account WHERE id BETWEEN ? AND ?", owner, owner + peers);
            factory.destroy();
        }
    }

    private static void collectPlanNodes(JsonNode node, List<JsonNode> out) {
        if (node == null || node.isMissingNode()) return;
        out.add(node);
        for (JsonNode child : node.path("Plans")) {
            collectPlanNodes(child, out);
        }
    }
}
