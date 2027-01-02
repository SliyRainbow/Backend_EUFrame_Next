package com.eypasoft.euframe.message.realtime;

import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class RealtimeOutboxBatchTest {
    private NamedParameterJdbcTemplate namedJdbc;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        namedJdbc = new NamedParameterJdbcTemplate(PostgresIntegrationDatabase.dataSource());
        objectMapper = JsonMapper.builder().build();
    }

    @Test
    void enqueueBatchInsertsFiftyEventsInOneSqlStatementWithValidJsonbPayloads() throws Exception {
        AtomicInteger commits = new AtomicInteger();
        AtomicInteger updateStatements = new AtomicInteger();
        DataSource instrumented = instrumentDataSource(PostgresIntegrationDatabase.dataSource(), commits, updateStatements);
        RealtimeOutboxService transactionalOutbox = transactionalProxy(instrumented, objectMapper);

        int batchSize = 50;
        List<RealtimeOutboxService.NewOutboxEvent> events = new ArrayList<>(batchSize);
        for (int i = 0; i < batchSize; i++) {
            events.add(new RealtimeOutboxService.NewOutboxEvent(
                    "NOTIFICATION",
                    "batch-notif-" + i,
                    RealtimeEventConsumer.NOTIFICATION_CREATED,
                    Map.of(
                            "userId", 1000L + i,
                            "index", i,
                            "nested", Map.of("title", "Notification #" + i, "escaped", "quote\"and\\slash")
                    )));
        }

        List<UUID> insertedIds = List.of();
        try {
            insertedIds = transactionalOutbox.enqueueBatch(events);

            assertThat(insertedIds).hasSize(batchSize);
            assertThat(commits.get()).isEqualTo(1);
            assertThat(updateStatements.get()).isEqualTo(1);

            List<Map<String, Object>> rows = namedJdbc.queryForList("""
                    SELECT id, aggregate_type, aggregate_id, event_type, status, attempts,
                           jsonb_typeof(payload) AS payload_type, payload::text AS payload_text
                    FROM message.outbox_event
                    WHERE id IN (:ids)
                    """, Map.of("ids", insertedIds));
            assertThat(rows).hasSize(batchSize);

            Map<UUID, Map<String, Object>> byId = new java.util.HashMap<>(batchSize);
            for (Map<String, Object> row : rows) {
                byId.put((UUID) row.get("id"), row);
            }
            for (int i = 0; i < batchSize; i++) {
                Map<String, Object> row = byId.get(insertedIds.get(i));
                assertThat(row).isNotNull();
                assertThat(row.get("aggregate_type")).isEqualTo("NOTIFICATION");
                assertThat(row.get("aggregate_id")).isEqualTo("batch-notif-" + i);
                assertThat(row.get("event_type")).isEqualTo(RealtimeEventConsumer.NOTIFICATION_CREATED);
                assertThat(row.get("status")).isEqualTo("PENDING");
                assertThat(row.get("attempts")).isEqualTo(0);
                assertThat(row.get("payload_type")).isEqualTo("object");

                JsonNode payload = objectMapper.readTree((String) row.get("payload_text"));
                assertThat(payload.path("userId").asLong()).isEqualTo(1000L + i);
                assertThat(payload.path("index").asInt()).isEqualTo(i);
                assertThat(payload.path("nested").path("title").asText()).isEqualTo("Notification #" + i);
                assertThat(payload.path("nested").path("escaped").asText()).isEqualTo("quote\"and\\slash");
            }
        } finally {
            if (!insertedIds.isEmpty()) {
                namedJdbc.update("DELETE FROM message.outbox_event WHERE id IN (:ids)", Map.of("ids", insertedIds));
            }
        }
    }

    @Test
    void enqueueBatchWithEmptyListExecutesNoStatements() {
        AtomicInteger commits = new AtomicInteger();
        AtomicInteger updateStatements = new AtomicInteger();
        DataSource instrumented = instrumentDataSource(PostgresIntegrationDatabase.dataSource(), commits, updateStatements);
        RealtimeOutboxService outbox = new RealtimeOutboxService(new NamedParameterJdbcTemplate(instrumented), objectMapper);

        assertThat(outbox.enqueueBatch(List.of())).isEmpty();
        assertThat(outbox.enqueueBatch(null)).isEmpty();
        assertThat(updateStatements.get()).isZero();
    }

    private static RealtimeOutboxService transactionalProxy(DataSource dataSource, ObjectMapper objectMapper) {
        var target = new RealtimeOutboxService(new NamedParameterJdbcTemplate(dataSource), objectMapper);
        var txManager = new DataSourceTransactionManager(dataSource);
        var txInterceptor = new TransactionInterceptor(txManager, new AnnotationTransactionAttributeSource());
        ProxyFactory factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAdvice(txInterceptor);
        return (RealtimeOutboxService) factory.getProxy();
    }

    private static DataSource instrumentDataSource(DataSource delegate, AtomicInteger commits, AtomicInteger updateStatements) {
        return (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    Object result = method.invoke(delegate, args);
                    if ("getConnection".equals(method.getName()) && result instanceof Connection connection) {
                        return instrumentConnection(connection, commits, updateStatements);
                    }
                    return result;
                });
    }

    private static Connection instrumentConnection(Connection delegate, AtomicInteger commits, AtomicInteger updateStatements) {
        return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    if ("commit".equals(method.getName())) {
                        commits.incrementAndGet();
                    }
                    Object result = method.invoke(delegate, args);
                    if ("prepareStatement".equals(method.getName()) && result instanceof PreparedStatement statement) {
                        return instrumentPreparedStatement(statement, updateStatements);
                    }
                    return result;
                });
    }

    private static PreparedStatement instrumentPreparedStatement(PreparedStatement delegate, AtomicInteger updateStatements) {
        return (PreparedStatement) Proxy.newProxyInstance(
                PreparedStatement.class.getClassLoader(),
                new Class<?>[]{PreparedStatement.class},
                (proxy, method, args) -> {
                    if ("executeUpdate".equals(method.getName()) || "executeLargeUpdate".equals(method.getName())) {
                        updateStatements.incrementAndGet();
                    }
                    return method.invoke(delegate, args);
                });
    }
}
