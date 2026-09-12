package com.eypasoft.euframe.message.realtime;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.time.Instant;

@Service
public class RealtimeOutboxService {

    private static final int MAX_ATTEMPTS = 10;

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public RealtimeOutboxService(NamedParameterJdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public UUID enqueue(String aggregateType, String aggregateId, String eventType, Object payload) {
        UUID id = UUID.randomUUID();
        try {
            jdbc.update("""
                    INSERT INTO message.outbox_event (
                        id, aggregate_type, aggregate_id, event_type, payload
                    ) VALUES (
                        :id, :aggregateType, :aggregateId, :eventType, CAST(:payload AS jsonb)
                    )
                    """, new MapSqlParameterSource()
                    .addValue("id", id)
                    .addValue("aggregateType", aggregateType)
                    .addValue("aggregateId", aggregateId)
                    .addValue("eventType", eventType)
                    .addValue("payload", objectMapper.writeValueAsString(payload)));
            return id;
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("实时事件序列化失败", e);
        }
    }

    @Transactional
    public List<OutboxRecord> claimBatch(int limit) {
        return jdbc.query("""
                WITH claimed AS (
                    SELECT id
                    FROM message.outbox_event
                    WHERE (status = 'PENDING' AND available_at <= CURRENT_TIMESTAMP)
                       OR (status = 'PROCESSING' AND locked_at < CURRENT_TIMESTAMP - INTERVAL '2 minutes')
                    ORDER BY created_at, id
                    FOR UPDATE SKIP LOCKED
                    LIMIT :limit
                )
                UPDATE message.outbox_event event
                SET status = 'PROCESSING', attempts = attempts + 1, locked_at = CURRENT_TIMESTAMP
                FROM claimed
                WHERE event.id = claimed.id
                RETURNING event.id, event.event_type, event.payload::text, event.attempts
                """, Map.of("limit", Math.max(1, Math.min(limit, 500))), (rs, rowNumber) ->
                new OutboxRecord(
                        rs.getObject("id", UUID.class),
                        rs.getString("event_type"),
                        rs.getString("payload"),
                        rs.getInt("attempts")
                ));
    }

    @Transactional
    public void markPublished(OutboxRecord record) {
        jdbc.update("""
                UPDATE message.outbox_event
                SET status = 'PUBLISHED', published_at = CURRENT_TIMESTAMP,
                    locked_at = NULL, last_error = NULL
                WHERE id = :id AND status = 'PROCESSING' AND attempts = :attempts
                """, Map.of("id", record.id(), "attempts", record.attempts()));
    }

    @Transactional
    public void markFailed(OutboxRecord record, Throwable error) {
        boolean dead = record.attempts() >= MAX_ATTEMPTS;
        int delaySeconds = Math.min(300, record.attempts() * record.attempts());
        String message = error == null || error.getMessage() == null
                ? "unknown publish failure"
                : error.getMessage();
        if (message.length() > 500) message = message.substring(0, 500);
        jdbc.update("""
                UPDATE message.outbox_event
                SET status = :status,
                    available_at = CURRENT_TIMESTAMP + make_interval(secs => :delaySeconds),
                    locked_at = NULL,
                    last_error = :lastError
                WHERE id = :id AND status = 'PROCESSING' AND attempts = :attempts
                """, new MapSqlParameterSource()
                .addValue("status", dead ? "DEAD" : "PENDING")
                .addValue("delaySeconds", delaySeconds)
                .addValue("lastError", message)
                .addValue("id", record.id())
                .addValue("attempts", record.attempts()));
    }

    @Transactional
    public int deletePublishedBefore(Instant cutoff, int limit) {
        if (cutoff == null) throw new IllegalArgumentException("outbox retention cutoff is required");
        int boundedLimit = Math.max(1, Math.min(limit, 10_000));
        return jdbc.update("""
                DELETE FROM message.outbox_event event
                WHERE event.id IN (
                    SELECT id
                    FROM message.outbox_event
                    WHERE status = 'PUBLISHED' AND published_at < :cutoff
                    ORDER BY published_at, id
                    LIMIT :limit
                )
                """, new MapSqlParameterSource()
                .addValue("cutoff", cutoff)
                .addValue("limit", boundedLimit));
    }

    public record OutboxRecord(UUID id, String eventType, String payload, int attempts) { }
}
