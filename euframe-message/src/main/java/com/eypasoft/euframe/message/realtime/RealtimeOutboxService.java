package com.eypasoft.euframe.message.realtime;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Service
public class RealtimeOutboxService {

    private static final int MAX_ATTEMPTS = 10;
    private static final int MAX_ERROR_LENGTH = 500;
    private static final int MAX_RETRY_DELAY_SECONDS = 300;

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
        } catch (JacksonException e) {
            throw new IllegalArgumentException("实时事件序列化失败", e);
        }
    }

    @Transactional
    public List<UUID> enqueueBatch(List<NewOutboxEvent> events) {
        if (events == null || events.isEmpty()) {
            return List.of();
        }
        List<NewOutboxEvent> validEvents = events.stream().filter(Objects::nonNull).toList();
        if (validEvents.isEmpty()) {
            return List.of();
        }
        int size = validEvents.size();
        List<UUID> ids = new ArrayList<>(size);
        List<String> aggregateTypes = new ArrayList<>(size);
        List<String> aggregateIds = new ArrayList<>(size);
        List<String> eventTypes = new ArrayList<>(size);
        List<String> payloads = new ArrayList<>(size);
        try {
            for (NewOutboxEvent event : validEvents) {
                ids.add(UUID.randomUUID());
                aggregateTypes.add(event.aggregateType());
                aggregateIds.add(event.aggregateId());
                eventTypes.add(event.eventType());
                payloads.add(objectMapper.writeValueAsString(event.payload()));
            }
        } catch (JacksonException e) {
            throw new IllegalArgumentException("实时事件序列化失败", e);
        }
        jdbc.update("""
                INSERT INTO message.outbox_event (
                    id, aggregate_type, aggregate_id, event_type, payload
                )
                SELECT
                    batch.id,
                    batch.aggregate_type,
                    batch.aggregate_id,
                    batch.event_type,
                    CAST(batch.payload AS jsonb)
                FROM unnest(
                    CAST(ARRAY[:ids] AS uuid[]),
                    CAST(ARRAY[:aggregateTypes] AS text[]),
                    CAST(ARRAY[:aggregateIds] AS text[]),
                    CAST(ARRAY[:eventTypes] AS text[]),
                    CAST(ARRAY[:payloads] AS text[])
                ) AS batch(id, aggregate_type, aggregate_id, event_type, payload)
                """, new MapSqlParameterSource()
                .addValue("ids", ids)
                .addValue("aggregateTypes", aggregateTypes)
                .addValue("aggregateIds", aggregateIds)
                .addValue("eventTypes", eventTypes)
                .addValue("payloads", payloads));
        return List.copyOf(ids);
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
                """, Map.of("limit", Math.clamp(limit, 1, 500)), (rs, rowNumber) ->
                new OutboxRecord(
                        rs.getObject("id", UUID.class),
                        rs.getString("event_type"),
                        rs.getString("payload"),
                        rs.getInt("attempts")
                ));
    }

    @Transactional
    public void settleBatch(List<OutboxRecord> published, List<FailedOutboxRecord> failed) {
        if (published != null && !published.isEmpty()) {
            markPublishedBatch(published);
        }
        if (failed != null && !failed.isEmpty()) {
            markFailedBatch(failed);
        }
    }

    private void markPublishedBatch(List<OutboxRecord> published) {
        List<OutboxRecord> sorted = published.stream()
                .sorted(Comparator.comparing(OutboxRecord::id))
                .toList();
        List<UUID> ids = new ArrayList<>(sorted.size());
        List<Integer> attempts = new ArrayList<>(sorted.size());
        for (OutboxRecord record : sorted) {
            ids.add(record.id());
            attempts.add(record.attempts());
        }
        jdbc.update("""
                UPDATE message.outbox_event event
                SET status = 'PUBLISHED',
                    published_at = CURRENT_TIMESTAMP,
                    locked_at = NULL,
                    last_error = NULL
                FROM unnest(
                    CAST(ARRAY[:ids] AS uuid[]),
                    CAST(ARRAY[:attempts] AS int4[])
                ) AS batch(id, attempts)
                WHERE event.id = batch.id
                  AND event.status = 'PROCESSING'
                  AND event.attempts = batch.attempts
                """, new MapSqlParameterSource()
                .addValue("ids", ids)
                .addValue("attempts", attempts));
    }

    private void markFailedBatch(List<FailedOutboxRecord> failed) {
        List<FailedOutboxRecord> sorted = failed.stream()
                .sorted(Comparator.comparing(item -> item.record().id()))
                .toList();
        List<UUID> ids = new ArrayList<>(sorted.size());
        List<Integer> attempts = new ArrayList<>(sorted.size());
        List<String> statuses = new ArrayList<>(sorted.size());
        List<Integer> delaySeconds = new ArrayList<>(sorted.size());
        List<String> lastErrors = new ArrayList<>(sorted.size());
        for (FailedOutboxRecord item : sorted) {
            OutboxRecord record = item.record();
            boolean dead = record.attempts() >= MAX_ATTEMPTS;
            ids.add(record.id());
            attempts.add(record.attempts());
            statuses.add(dead ? "DEAD" : "PENDING");
            delaySeconds.add(Math.min(MAX_RETRY_DELAY_SECONDS, record.attempts() * record.attempts()));
            lastErrors.add(formatErrorMessage(item.error()));
        }
        jdbc.update("""
                UPDATE message.outbox_event event
                SET status = batch.status,
                    available_at = CURRENT_TIMESTAMP + make_interval(secs => batch.delay_seconds),
                    locked_at = NULL,
                    last_error = batch.last_error
                FROM unnest(
                    CAST(ARRAY[:ids] AS uuid[]),
                    CAST(ARRAY[:attempts] AS int4[]),
                    CAST(ARRAY[:statuses] AS text[]),
                    CAST(ARRAY[:delaySeconds] AS int4[]),
                    CAST(ARRAY[:lastErrors] AS text[])
                ) AS batch(id, attempts, status, delay_seconds, last_error)
                WHERE event.id = batch.id
                  AND event.status = 'PROCESSING'
                  AND event.attempts = batch.attempts
                """, new MapSqlParameterSource()
                .addValue("ids", ids)
                .addValue("attempts", attempts)
                .addValue("statuses", statuses)
                .addValue("delaySeconds", delaySeconds)
                .addValue("lastErrors", lastErrors));
    }

    private static String formatErrorMessage(Throwable error) {
        String message = error == null || error.getMessage() == null
                ? "unknown publish failure"
                : error.getMessage();
        return message.length() > MAX_ERROR_LENGTH ? message.substring(0, MAX_ERROR_LENGTH) : message;
    }

    @Transactional
    public int deletePublishedBefore(Instant cutoff, int limit) {
        if (cutoff == null) throw new IllegalArgumentException("outbox retention cutoff is required");
        int boundedLimit = Math.clamp(limit, 1, 10_000);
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

    public record NewOutboxEvent(String aggregateType, String aggregateId, String eventType, Object payload) { }

    public record OutboxRecord(UUID id, String eventType, String payload, int attempts) { }

    public record FailedOutboxRecord(OutboxRecord record, Throwable error) { }
}
