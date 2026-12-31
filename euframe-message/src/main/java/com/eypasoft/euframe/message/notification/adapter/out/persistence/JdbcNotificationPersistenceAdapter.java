package com.eypasoft.euframe.message.notification.adapter.out.persistence;

import com.eypasoft.euframe.common.model.PageSizePolicy;
import com.eypasoft.euframe.message.notification.application.NotificationCategory;
import com.eypasoft.euframe.message.notification.application.port.out.NotificationPersistencePort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Bounded keyset queries and recipient-scoped mutations for notification facts. */
@Repository
public class JdbcNotificationPersistenceAdapter implements NotificationPersistencePort {
    private static final TypeReference<Map<String, String>> PAYLOAD_TYPE = new TypeReference<>() { };
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public JdbcNotificationPersistenceAdapter(NamedParameterJdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<NotificationRecord> insertIfAbsent(NewNotification notification) {
        return jdbc.query("""
                INSERT INTO message.notification
                    (user_id, type, actor_id, target_type, target_id, payload, dedupe_key)
                VALUES (:userId, :type, :actorId, :targetType, :targetId, CAST(:payload AS jsonb), :dedupeKey)
                ON CONFLICT (dedupe_key) WHERE dedupe_key IS NOT NULL DO NOTHING
                RETURNING id, user_id, type, actor_id, target_type, target_id, payload, read_at, created_at
                """, new MapSqlParameterSource()
                .addValue("userId", notification.userId()).addValue("type", notification.type())
                .addValue("actorId", notification.actorId(), java.sql.Types.BIGINT)
                .addValue("targetType", notification.targetType()).addValue("targetId", notification.targetId())
                .addValue("payload", writePayload(notification.payload()))
                .addValue("dedupeKey", notification.dedupeKey(), java.sql.Types.VARCHAR),
                this::mapRow).stream().findFirst();
    }

    @Override
    public List<NotificationRecord> findBefore(long userId, Long cursor, int limit, NotificationCategory category) {
        if (limit < 1 || limit > PageSizePolicy.PUBLIC.resolve(Integer.MAX_VALUE) + 1) {
            throw new IllegalArgumentException("Notification query requires a bounded page plus one lookahead row");
        }
        NotificationCategory resolved = category == null ? NotificationCategory.ALL : category;
        String categoryPredicate = categoryPredicate(resolved);
        String cursorPredicate = cursor == null ? "" : " AND id < :cursor";
        var parameters = new MapSqlParameterSource("userId", userId)
                .addValue("limit", limit)
                .addValue("cursor", cursor);
        bindCategoryParameters(parameters, resolved);
        return jdbc.query("""
                SELECT id, user_id, type, actor_id, target_type, target_id, payload, read_at, created_at
                FROM message.notification WHERE user_id = :userId
                """ + categoryPredicate + cursorPredicate + " ORDER BY id DESC LIMIT :limit", parameters, this::mapRow);
    }

    @Override
    public UnreadCounts unreadCounts(long userId) {
        var parameters = new MapSqlParameterSource("userId", userId)
                .addValue("replyTypes", NotificationCategory.REPLY_TYPES)
                .addValue("mentionTypes", NotificationCategory.MENTION_TYPES)
                .addValue("likeTypes", NotificationCategory.LIKE_TYPES);
        UnreadCounts counts = jdbc.queryForObject("""
                SELECT
                    count(*) AS total,
                    count(*) FILTER (WHERE actor_id IS NULL) AS system_unread,
                    count(*) FILTER (WHERE actor_id IS NOT NULL) AS interactions_unread,
                    count(*) FILTER (WHERE type IN (:replyTypes)) AS replies_unread,
                    count(*) FILTER (WHERE type IN (:mentionTypes)) AS mentions_unread,
                    count(*) FILTER (WHERE type IN (:likeTypes)) AS likes_unread
                FROM message.notification WHERE user_id = :userId AND read_at IS NULL
                """, parameters, (rs, rowNum) -> new UnreadCounts(
                rs.getLong("total"),
                rs.getLong("system_unread"),
                rs.getLong("interactions_unread"),
                rs.getLong("replies_unread"),
                rs.getLong("mentions_unread"),
                rs.getLong("likes_unread")));
        return counts == null ? new UnreadCounts(0, 0, 0, 0, 0, 0) : counts;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int markRead(long userId, long notificationId) {
        return jdbc.update("""
                UPDATE message.notification SET read_at = CURRENT_TIMESTAMP
                WHERE id = :id AND user_id = :userId AND read_at IS NULL
                """, Map.of("id", notificationId, "userId", userId));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int markAllRead(long userId) {
        return markAllRead(userId, NotificationCategory.ALL);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int markAllRead(long userId, NotificationCategory category) {
        NotificationCategory resolved = category == null ? NotificationCategory.ALL : category;
        var parameters = new MapSqlParameterSource("userId", userId);
        bindCategoryParameters(parameters, resolved);
        return jdbc.update("""
                UPDATE message.notification SET read_at = CURRENT_TIMESTAMP
                WHERE user_id = :userId AND read_at IS NULL
                """ + categoryPredicate(resolved), parameters);
    }

    @Override
    public NotificationPreferences findPreferences(long userId) {
        return jdbc.query("""
                SELECT mute_replies, mute_mentions, mute_likes, mute_system
                FROM message.notification_preference
                WHERE user_id = :userId
                """, Map.of("userId", userId), (rs, rowNum) -> new NotificationPreferences(
                rs.getBoolean("mute_replies"),
                rs.getBoolean("mute_mentions"),
                rs.getBoolean("mute_likes"),
                rs.getBoolean("mute_system"))).stream().findFirst().orElse(NotificationPreferences.DEFAULT);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public NotificationPreferences savePreferences(long userId, NotificationPreferenceUpdate update) {
        var parameters = new MapSqlParameterSource("userId", userId)
                .addValue("muteReplies", update == null ? null : update.muteReplies(), java.sql.Types.BOOLEAN)
                .addValue("muteMentions", update == null ? null : update.muteMentions(), java.sql.Types.BOOLEAN)
                .addValue("muteLikes", update == null ? null : update.muteLikes(), java.sql.Types.BOOLEAN)
                .addValue("muteSystem", update == null ? null : update.muteSystem(), java.sql.Types.BOOLEAN);
        return jdbc.queryForObject("""
                INSERT INTO message.notification_preference
                    (user_id, mute_replies, mute_mentions, mute_likes, mute_system)
                VALUES (
                    :userId,
                    COALESCE(:muteReplies, false),
                    COALESCE(:muteMentions, false),
                    COALESCE(:muteLikes, false),
                    COALESCE(:muteSystem, false)
                )
                ON CONFLICT (user_id) DO UPDATE SET
                    mute_replies = COALESCE(:muteReplies, message.notification_preference.mute_replies),
                    mute_mentions = COALESCE(:muteMentions, message.notification_preference.mute_mentions),
                    mute_likes = COALESCE(:muteLikes, message.notification_preference.mute_likes),
                    mute_system = COALESCE(:muteSystem, message.notification_preference.mute_system),
                    updated_at = CURRENT_TIMESTAMP
                RETURNING mute_replies, mute_mentions, mute_likes, mute_system
                """, parameters, (rs, rowNum) -> new NotificationPreferences(
                rs.getBoolean("mute_replies"),
                rs.getBoolean("mute_mentions"),
                rs.getBoolean("mute_likes"),
                rs.getBoolean("mute_system")));
    }

    private static String categoryPredicate(NotificationCategory category) {
        return switch (category) {
            case ALL -> "";
            case SYSTEM -> " AND actor_id IS NULL";
            case INTERACTIONS -> " AND actor_id IS NOT NULL";
            case REPLIES, MENTIONS, LIKES -> " AND type IN (:categoryTypes)";
        };
    }

    private static void bindCategoryParameters(MapSqlParameterSource parameters, NotificationCategory category) {
        switch (category) {
            case REPLIES -> parameters.addValue("categoryTypes", NotificationCategory.REPLY_TYPES);
            case MENTIONS -> parameters.addValue("categoryTypes", NotificationCategory.MENTION_TYPES);
            case LIKES -> parameters.addValue("categoryTypes", NotificationCategory.LIKE_TYPES);
            case ALL, SYSTEM, INTERACTIONS -> {
            }
        }
    }

    private NotificationRecord mapRow(ResultSet rs, int rowNumber) throws SQLException {
        return new NotificationRecord(rs.getLong("id"), rs.getLong("user_id"), rs.getString("type"),
                rs.getObject("actor_id", Long.class), rs.getString("target_type"), rs.getString("target_id"),
                readPayload(rs.getString("payload")), rs.getTimestamp("read_at") != null,
                rs.getTimestamp("created_at").toInstant());
    }

    private String writePayload(Map<String, String> payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Notification payload cannot be serialized", exception);
        }
    }

    private Map<String, String> readPayload(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            return objectMapper.readValue(json, PAYLOAD_TYPE);
        } catch (JsonProcessingException exception) {
            // Keep the existing display fallback for legacy malformed snapshots.
            return Map.of();
        }
    }
}
