package com.eypasoft.euframe.message.notification.application;

import com.eypasoft.euframe.message.notification.adapter.in.web.dto.NotificationDTO;
import com.eypasoft.euframe.message.notification.adapter.in.web.dto.NotificationPageDTO;
import com.eypasoft.euframe.message.realtime.RealtimeEventConsumer;
import com.eypasoft.euframe.message.realtime.RealtimeEventPayloads;
import com.eypasoft.euframe.message.realtime.RealtimeOutboxService;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 站内通知：落库 + 经 realtime outbox 推送在线端。
 * record 用 REQUIRES_NEW 独立事务——通知是业务主流程（发帖/回帖/审核）的旁路，
 * 自身失败由调用侧（装配适配器）吞掉，不影响主流程；主流程回滚也最多多一条通知。
 */
@Service
public class NotificationService {
    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 50;
    private static final TypeReference<Map<String, String>> PAYLOAD_TYPE = new TypeReference<>() { };

    private final NamedParameterJdbcTemplate jdbc;
    private final RealtimeOutboxService outbox;
    private final IdentityAccountDirectory accounts;
    private final ObjectMapper objectMapper;

    public NotificationService(NamedParameterJdbcTemplate jdbc,
                               RealtimeOutboxService outbox,
                               IdentityAccountDirectory accounts,
                               ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.outbox = outbox;
        this.accounts = accounts;
        this.objectMapper = objectMapper;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(long userId, String type, Long actorId, String targetType, String targetId,
                       Map<String, String> payload) {
        record(userId, type, actorId, targetType, targetId, payload, null);
    }

    /**
     * dedupeKey 非空时同键只会落一条通知（点赞反复取消再点、编辑帖子重复 @ 同一人都不刷屏）；
     * 被去重掉的调用是空操作，不推实时事件。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(long userId, String type, Long actorId, String targetType, String targetId,
                       Map<String, String> payload, String dedupeKey) {
        Map<String, String> safePayload = payload == null ? Map.of() : payload;
        List<NotificationRow> inserted = jdbc.query("""
                        INSERT INTO message.notification
                            (user_id, type, actor_id, target_type, target_id, payload, dedupe_key)
                        VALUES (:userId, :type, :actorId, :targetType, :targetId, CAST(:payload AS jsonb), :dedupeKey)
                        ON CONFLICT (dedupe_key) WHERE dedupe_key IS NOT NULL DO NOTHING
                        RETURNING id, created_at
                        """,
                new MapSqlParameterSource()
                        .addValue("userId", userId)
                        .addValue("type", type)
                        .addValue("actorId", actorId, java.sql.Types.BIGINT)
                        .addValue("targetType", targetType == null ? "" : targetType)
                        .addValue("targetId", targetId == null ? "" : targetId)
                        .addValue("payload", writePayload(safePayload))
                        .addValue("dedupeKey", dedupeKey, java.sql.Types.VARCHAR),
                (rs, i) -> new NotificationRow(rs.getLong("id"), userId, type, actorId,
                        targetType == null ? "" : targetType, targetId == null ? "" : targetId,
                        safePayload, false, rs.getTimestamp("created_at").toInstant()));
        if (inserted.isEmpty()) return;

        NotificationRow row = inserted.getFirst();
        // 在线端实时角标/插入；离线用户下次拉列表补齐
        outbox.enqueue("NOTIFICATION", String.valueOf(row.id()),
                RealtimeEventConsumer.NOTIFICATION_CREATED,
                new RealtimeEventPayloads.NotificationCreated(userId, toDTO(row, resolveActors(List.of(row)))));
    }

    @Transactional(readOnly = true)
    public NotificationPageDTO list(long userId, Long cursor, int size) {
        int limit = size <= 0 ? DEFAULT_PAGE_SIZE : Math.min(size, MAX_PAGE_SIZE);
        StringBuilder sql = new StringBuilder("""
                SELECT id, user_id, type, actor_id, target_type, target_id, payload, read_at, created_at
                FROM message.notification
                WHERE user_id = :userId
                """);
        MapSqlParameterSource params = new MapSqlParameterSource("userId", userId)
                .addValue("limit", limit + 1);
        if (cursor != null) {
            sql.append(" AND id < :cursor");
            params.addValue("cursor", cursor);
        }
        sql.append(" ORDER BY id DESC LIMIT :limit");
        List<NotificationRow> rows = jdbc.query(sql.toString(), params, this::mapRow);
        boolean hasMore = rows.size() > limit;
        List<NotificationRow> page = hasMore ? rows.subList(0, limit) : rows;
        Long nextCursor = hasMore && !page.isEmpty() ? page.getLast().id() : null;
        Map<Long, IdentityAccountView> actors = resolveActors(page);
        return new NotificationPageDTO(
                page.stream().map(row -> toDTO(row, actors)).toList(),
                nextCursor, hasMore, unreadCount(userId));
    }

    @Transactional(readOnly = true)
    public long unreadCount(long userId) {
        Long count = jdbc.queryForObject("""
                SELECT count(*) FROM message.notification WHERE user_id = :userId AND read_at IS NULL
                """, Map.of("userId", userId), Long.class);
        return count == null ? 0 : count;
    }

    @Transactional
    public int markRead(long userId, long notificationId) {
        return jdbc.update("""
                UPDATE message.notification SET read_at = CURRENT_TIMESTAMP
                WHERE id = :id AND user_id = :userId AND read_at IS NULL
                """, Map.of("id", notificationId, "userId", userId));
    }

    @Transactional
    public int markAllRead(long userId) {
        return jdbc.update("""
                UPDATE message.notification SET read_at = CURRENT_TIMESTAMP
                WHERE user_id = :userId AND read_at IS NULL
                """, Map.of("userId", userId));
    }

    private Map<Long, IdentityAccountView> resolveActors(List<NotificationRow> rows) {
        Set<Long> ids = new HashSet<>();
        for (NotificationRow row : rows) {
            if (row.actorId() != null) ids.add(row.actorId());
        }
        return ids.isEmpty() ? Map.of() : accounts.findByIds(ids);
    }

    private NotificationDTO toDTO(NotificationRow row, Map<Long, IdentityAccountView> actors) {
        IdentityAccountView actor = row.actorId() == null ? null : actors.get(row.actorId());
        return new NotificationDTO(
                row.id(), row.type(), row.actorId(),
                actor == null ? null : actor.nickname(),
                actor == null ? null : actor.avatar(),
                row.targetType(), row.targetId(), row.payload(), row.read(), row.createdAt());
    }

    private NotificationRow mapRow(ResultSet rs, int rowNum) throws SQLException {
        long actorId = rs.getLong("actor_id");
        boolean hasActor = !rs.wasNull();
        return new NotificationRow(
                rs.getLong("id"),
                rs.getLong("user_id"),
                rs.getString("type"),
                hasActor ? actorId : null,
                rs.getString("target_type"),
                rs.getString("target_id"),
                readPayload(rs.getString("payload")),
                rs.getTimestamp("read_at") != null,
                rs.getTimestamp("created_at").toInstant());
    }

    private String writePayload(Map<String, String> payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("通知 payload 序列化失败", e);
        }
    }

    private Map<String, String> readPayload(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            return objectMapper.readValue(json, PAYLOAD_TYPE);
        } catch (JsonProcessingException e) {
            return Map.of();
        }
    }

    private record NotificationRow(
            long id, long userId, String type, Long actorId,
            String targetType, String targetId, Map<String, String> payload,
            boolean read, Instant createdAt
    ) { }
}
