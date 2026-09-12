package com.eypasoft.euframe.message.realtime;

import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.Map;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;

class RealtimeOutboxPersistenceIntegrationTest {
    private JdbcTemplate jdbc;
    private RealtimeOutboxService outbox;

    @BeforeEach
    void setup() {
        var source = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(source);
        outbox = new RealtimeOutboxService(new NamedParameterJdbcTemplate(source), new ObjectMapper());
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
            outbox.markPublished(first);
            outbox.markFailed(first, new IllegalStateException("late failure"));
            assertThat(status(id)).isEqualTo("PROCESSING");
            outbox.markPublished(next);
            assertThat(status(id)).isEqualTo("PUBLISHED");
        } finally { jdbc.update("DELETE FROM message.outbox_event WHERE id = ?", id); }
    }

    @Test
    void failedPublicationRetainsTheEventWithABoundedRetryTime() {
        UUID id = outbox.enqueue("TEST", "retry", "TEST", Map.of());
        try {
            var record = outbox.claimBatch(100).stream().filter(r -> r.id().equals(id)).findFirst().orElseThrow();
            outbox.markFailed(record, new IllegalStateException("not delivered"));
            assertThat(status(id)).isEqualTo("PENDING");
            assertThat(jdbc.queryForObject("SELECT available_at > CURRENT_TIMESTAMP FROM message.outbox_event WHERE id = ?", Boolean.class, id)).isTrue();
        } finally { jdbc.update("DELETE FROM message.outbox_event WHERE id = ?", id); }
    }

    private String status(UUID id) {
        return jdbc.queryForObject("SELECT status FROM message.outbox_event WHERE id = ?", String.class, id);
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
