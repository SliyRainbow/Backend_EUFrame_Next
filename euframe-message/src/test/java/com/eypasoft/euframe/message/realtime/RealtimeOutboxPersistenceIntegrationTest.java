package com.eypasoft.euframe.message.realtime;

import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;

class RealtimeOutboxPersistenceIntegrationTest {
    private JdbcTemplate jdbc;
    private RealtimeOutboxService outbox;

    @BeforeEach
    void setup() {
        var source = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(source);
        outbox = new RealtimeOutboxService(new NamedParameterJdbcTemplate(source), JsonMapper.builder().build());
    }

    @Test
    void expiredClaimsAreRecoveredAndStaleOwnersCannotChangeTheNewAttempt() {
        UUID id = outbox.enqueue("TEST", "fencing", "TEST", Map.of());
        try {
            var first = outbox.claimBatch(100).stream().filter(r -> r.id().equals(id)).findFirst().orElseThrow();
            assertThat(outbox.claimBatch(100)).noneMatch(r -> r.id().equals(id));
            jdbc.update("UPDATE message.outbox_event SET locked_at = now() - interval '3 minutes' WHERE id = ?", id);
            var next = outbox.claimBatch(100).stream().filter(r -> r.id().equals(id)).findFirst().orElseThrow();
            assertThat(next.attempts()).isEqualTo(first.attempts() + 1);
            outbox.settleBatch(List.of(first), List.of());
            outbox.settleBatch(
                    List.of(),
                    List.of(new RealtimeOutboxService.FailedOutboxRecord(first, new IllegalStateException("late failure"))));
            assertThat(status(id)).isEqualTo("PROCESSING");
            outbox.settleBatch(List.of(next), List.of());
            assertThat(status(id)).isEqualTo("PUBLISHED");
        } finally { jdbc.update("DELETE FROM message.outbox_event WHERE id = ?", id); }
    }

    @Test
    void failedPublicationRetainsTheEventWithABoundedRetryTime() {
        UUID id = outbox.enqueue("TEST", "retry", "TEST", Map.of());
        try {
            var record = outbox.claimBatch(100).stream().filter(r -> r.id().equals(id)).findFirst().orElseThrow();
            outbox.settleBatch(
                    List.of(),
                    List.of(new RealtimeOutboxService.FailedOutboxRecord(record, new IllegalStateException("not delivered"))));
            assertThat(status(id)).isEqualTo("PENDING");
            assertThat(jdbc.queryForObject("SELECT available_at > CURRENT_TIMESTAMP FROM message.outbox_event WHERE id = ?", Boolean.class, id)).isTrue();
        } finally { jdbc.update("DELETE FROM message.outbox_event WHERE id = ?", id); }
    }

    @Test
    void batchSettlementPreservesStaleOwnerFencingForPublishedAndFailedRows() {
        UUID pubId = outbox.enqueue("TEST", "batch-fence-pub", "TEST", Map.of());
        UUID failId = outbox.enqueue("TEST", "batch-fence-fail", "TEST", Map.of());
        try {
            var firstClaim = outbox.claimBatch(100);
            var stalePub = firstClaim.stream().filter(r -> r.id().equals(pubId)).findFirst().orElseThrow();
            var staleFail = firstClaim.stream().filter(r -> r.id().equals(failId)).findFirst().orElseThrow();
            jdbc.update("UPDATE message.outbox_event SET locked_at = now() - interval '3 minutes' WHERE id IN (?, ?)",
                    pubId, failId);
            var secondClaim = outbox.claimBatch(100);
            var currentPub = secondClaim.stream().filter(r -> r.id().equals(pubId)).findFirst().orElseThrow();
            var currentFail = secondClaim.stream().filter(r -> r.id().equals(failId)).findFirst().orElseThrow();
            assertThat(currentPub.attempts()).isEqualTo(stalePub.attempts() + 1);
            assertThat(currentFail.attempts()).isEqualTo(staleFail.attempts() + 1);

            outbox.settleBatch(
                    List.of(stalePub),
                    List.of(new RealtimeOutboxService.FailedOutboxRecord(staleFail, new IllegalStateException("stale failure"))));
            assertThat(status(pubId)).isEqualTo("PROCESSING");
            assertThat(status(failId)).isEqualTo("PROCESSING");
            assertThat(lastError(failId)).isNull();

            outbox.settleBatch(
                    List.of(currentPub),
                    List.of(new RealtimeOutboxService.FailedOutboxRecord(currentFail, new IllegalStateException("current failure"))));
            assertThat(status(pubId)).isEqualTo("PUBLISHED");
            assertThat(status(failId)).isEqualTo("PENDING");
            assertThat(lastError(failId)).isEqualTo("current failure");
        } finally {
            jdbc.update("DELETE FROM message.outbox_event WHERE id IN (?, ?)", pubId, failId);
        }
    }

    @Test
    void batchSettlementAppliesStatusBackoffAndErrorTruncationForMixedOutcomes() {
        UUID pubA = outbox.enqueue("TEST", "mixed-pub-a", "TEST", Map.of());
        UUID pubB = outbox.enqueue("TEST", "mixed-pub-b", "TEST", Map.of());
        UUID retryOne = outbox.enqueue("TEST", "mixed-retry-1", "TEST", Map.of());
        UUID retryFive = outbox.enqueue("TEST", "mixed-retry-5", "TEST", Map.of());
        UUID deadTen = outbox.enqueue("TEST", "mixed-dead-10", "TEST", Map.of());
        UUID deadCapped = outbox.enqueue("TEST", "mixed-dead-20", "TEST", Map.of());
        List<UUID> allIds = List.of(pubA, pubB, retryOne, retryFive, deadTen, deadCapped);
        try {
            jdbc.update("UPDATE message.outbox_event SET attempts = 4 WHERE id = ?", retryFive);
            jdbc.update("UPDATE message.outbox_event SET attempts = 9 WHERE id = ?", deadTen);
            jdbc.update("UPDATE message.outbox_event SET attempts = 19 WHERE id = ?", deadCapped);
            var claimed = outbox.claimBatch(100).stream()
                    .filter(r -> allIds.contains(r.id()))
                    .sorted(Comparator.comparing(RealtimeOutboxService.OutboxRecord::id).reversed())
                    .toList();
            assertThat(claimed).hasSize(6);

            String longError = "x".repeat(650);
            List<RealtimeOutboxService.OutboxRecord> published = claimed.stream()
                    .filter(r -> r.id().equals(pubA) || r.id().equals(pubB))
                    .toList();
            List<RealtimeOutboxService.FailedOutboxRecord> failed = new ArrayList<>();
            for (var record : claimed) {
                if (record.id().equals(retryOne)) {
                    failed.add(new RealtimeOutboxService.FailedOutboxRecord(record, new IllegalStateException("transient")));
                } else if (record.id().equals(retryFive)) {
                    failed.add(new RealtimeOutboxService.FailedOutboxRecord(record, new IllegalStateException(longError)));
                } else if (record.id().equals(deadTen)) {
                    failed.add(new RealtimeOutboxService.FailedOutboxRecord(record, new IllegalStateException((String) null)));
                } else if (record.id().equals(deadCapped)) {
                    failed.add(new RealtimeOutboxService.FailedOutboxRecord(record, null));
                }
            }

            outbox.settleBatch(published, failed);

            assertThat(status(pubA)).isEqualTo("PUBLISHED");
            assertThat(status(pubB)).isEqualTo("PUBLISHED");
            assertThat(jdbc.queryForObject(
                    "SELECT published_at IS NOT NULL AND locked_at IS NULL AND last_error IS NULL FROM message.outbox_event WHERE id = ?",
                    Boolean.class, pubA)).isTrue();

            assertThat(status(retryOne)).isEqualTo("PENDING");
            assertThat(lastError(retryOne)).isEqualTo("transient");
            assertThat(remainingBackoffSeconds(retryOne)).isBetween(0.0, 2.0);

            assertThat(status(retryFive)).isEqualTo("PENDING");
            assertThat(lastError(retryFive)).hasSize(500).isEqualTo("x".repeat(500));
            assertThat(remainingBackoffSeconds(retryFive)).isBetween(20.0, 26.0);

            assertThat(status(deadTen)).isEqualTo("DEAD");
            assertThat(lastError(deadTen)).isEqualTo("unknown publish failure");
            assertThat(remainingBackoffSeconds(deadTen)).isBetween(95.0, 101.0);

            assertThat(status(deadCapped)).isEqualTo("DEAD");
            assertThat(lastError(deadCapped)).isEqualTo("unknown publish failure");
            assertThat(remainingBackoffSeconds(deadCapped)).isBetween(295.0, 301.0);
        } finally {
            for (UUID id : allIds) {
                jdbc.update("DELETE FROM message.outbox_event WHERE id = ?", id);
            }
        }
    }

    @Test
    void batchSettlementExecutesOneCommitAndAtMostTwoUpdateStatementsPerHundredEventBatch() {
        AtomicInteger commits = new AtomicInteger();
        AtomicInteger updateStatements = new AtomicInteger();
        DataSource instrumented = instrumentDataSource(PostgresIntegrationDatabase.dataSource(), commits, updateStatements);
        RealtimeOutboxService transactionalOutbox = transactionalProxy(instrumented);

        List<UUID> allPublishedIds = enqueueBatch(100, "count-pub");
        List<UUID> allFailedIds = enqueueBatch(100, "count-fail");
        List<UUID> mixedIds = enqueueBatch(100, "count-mixed");
        try {
            var publishedBatch = claimExact(allPublishedIds);
            commits.set(0);
            updateStatements.set(0);
            transactionalOutbox.settleBatch(publishedBatch, List.of());
            assertThat(commits.get()).isEqualTo(1);
            assertThat(updateStatements.get()).isEqualTo(1);
            assertThat(countByStatus(allPublishedIds, "PUBLISHED")).isEqualTo(100);

            var failedBatch = claimExact(allFailedIds);
            var failedOutcomes = failedBatch.stream()
                    .map(r -> new RealtimeOutboxService.FailedOutboxRecord(r, new IllegalStateException("nack")))
                    .toList();
            commits.set(0);
            updateStatements.set(0);
            transactionalOutbox.settleBatch(List.of(), failedOutcomes);
            assertThat(commits.get()).isEqualTo(1);
            assertThat(updateStatements.get()).isEqualTo(1);
            assertThat(countByStatus(allFailedIds, "PENDING")).isEqualTo(100);

            var mixedBatch = claimExact(mixedIds);
            var mixedPublished = mixedBatch.subList(0, 50);
            var mixedFailed = mixedBatch.subList(50, 100).stream()
                    .map(r -> new RealtimeOutboxService.FailedOutboxRecord(r, new IllegalStateException("timeout")))
                    .toList();
            commits.set(0);
            updateStatements.set(0);
            transactionalOutbox.settleBatch(mixedPublished, mixedFailed);
            assertThat(commits.get()).isEqualTo(1);
            assertThat(updateStatements.get()).isEqualTo(2);
            assertThat(countByStatus(mixedIds, "PUBLISHED")).isEqualTo(50);
            assertThat(countByStatus(mixedIds, "PENDING")).isEqualTo(50);
        } finally {
            deleteBatch(allPublishedIds);
            deleteBatch(allFailedIds);
            deleteBatch(mixedIds);
        }
    }

    private List<UUID> enqueueBatch(int count, String prefix) {
        List<UUID> ids = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            ids.add(outbox.enqueue("TEST", prefix + "-" + i, "TEST", Map.of("index", i)));
        }
        return ids;
    }

    private List<RealtimeOutboxService.OutboxRecord> claimExact(List<UUID> ids) {
        List<RealtimeOutboxService.OutboxRecord> claimed = new ArrayList<>(ids.size());
        while (claimed.size() < ids.size()) {
            var batch = outbox.claimBatch(100);
            if (batch.isEmpty()) break;
            for (var record : batch) {
                if (ids.contains(record.id())) {
                    claimed.add(record);
                }
            }
        }
        assertThat(claimed).hasSize(ids.size());
        return claimed;
    }

    private int countByStatus(List<UUID> ids, String expectedStatus) {
        Integer count = new NamedParameterJdbcTemplate(PostgresIntegrationDatabase.dataSource()).queryForObject(
                "SELECT count(*) FROM message.outbox_event WHERE id IN (:ids) AND status = :status",
                Map.of("ids", ids, "status", expectedStatus),
                Integer.class);
        return count == null ? 0 : count;
    }

    private void deleteBatch(List<UUID> ids) {
        if (ids.isEmpty()) return;
        new NamedParameterJdbcTemplate(PostgresIntegrationDatabase.dataSource()).update(
                "DELETE FROM message.outbox_event WHERE id IN (:ids)", Map.of("ids", ids));
    }

    private static RealtimeOutboxService transactionalProxy(DataSource dataSource) {
        var target = new RealtimeOutboxService(new NamedParameterJdbcTemplate(dataSource), JsonMapper.builder().build());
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

    private String status(UUID id) {
        return jdbc.queryForObject("SELECT status FROM message.outbox_event WHERE id = ?", String.class, id);
    }

    private String lastError(UUID id) {
        return jdbc.queryForObject("SELECT last_error FROM message.outbox_event WHERE id = ?", String.class, id);
    }

    private double remainingBackoffSeconds(UUID id) {
        Double seconds = jdbc.queryForObject(
                "SELECT EXTRACT(EPOCH FROM (available_at - CURRENT_TIMESTAMP)) FROM message.outbox_event WHERE id = ?",
                Double.class, id);
        return seconds == null ? 0.0 : seconds;
    }

    @Test
    void aSecondWorkerSkipsRowsCurrentlyLockedByTheFirstWorker() throws Exception {
        UUID first = outbox.enqueue("TEST", "worker-a", "TEST", Map.of());
        UUID second = outbox.enqueue("TEST", "worker-b", "TEST", Map.of());
        try (var connection = PostgresIntegrationDatabase.dataSource().getConnection()) {
            connection.setAutoCommit(false);
            try (var statement = connection.prepareStatement("SELECT id FROM message.outbox_event WHERE id = ? FOR UPDATE")) {
                statement.setObject(1, first);
                try (var result = statement.executeQuery()) { assertThat(result.next()).isTrue(); }
                var claimed = outbox.claimBatch(100);
                assertThat(claimed).noneMatch(r -> r.id().equals(first)).anyMatch(r -> r.id().equals(second));
            } finally { connection.rollback(); }
        } finally {
            jdbc.update("DELETE FROM message.outbox_event WHERE id IN (?, ?)", first, second);
        }
    }
}
