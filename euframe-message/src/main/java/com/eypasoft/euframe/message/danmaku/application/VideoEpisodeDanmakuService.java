package com.eypasoft.euframe.message.danmaku.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.utils.HtmlEscapeUtil;
import com.eypasoft.euframe.message.danmaku.adapter.in.web.dto.VideoEpisodeDanmakuPayload;
import com.eypasoft.euframe.message.danmaku.adapter.in.web.dto.VideoEpisodeDanmakuPage;
import com.eypasoft.euframe.message.danmaku.adapter.in.web.dto.VideoEpisodeDanmakuView;
import com.eypasoft.euframe.message.realtime.RealtimeEventConsumer;
import com.eypasoft.euframe.message.realtime.RealtimeEventPayloads;
import com.eypasoft.euframe.message.realtime.RealtimeOutboxService;
import com.eypasoft.euframe.user.api.AccountStandingSql;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

@Service
public class VideoEpisodeDanmakuService {

    public static final int DEFAULT_HISTORY_PAGE_SIZE = 200;
    public static final int MAX_HISTORY_PAGE_SIZE = 500;
    private static final java.util.regex.Pattern FORBIDDEN = java.util.regex.Pattern.compile(
            "[\\x00-\\x1F\\x7F-\\x9F\\u200B-\\u200F\\u202A-\\u202E\\u2066-\\u2069\\uFEFF]"
    );
    private static final String AUTHOR_IN_GOOD_STANDING = AccountStandingSql.inGoodStanding("d.user_id");

    private final NamedParameterJdbcTemplate jdbc;
    private final RealtimeOutboxService outbox;

    public VideoEpisodeDanmakuService(NamedParameterJdbcTemplate jdbc, RealtimeOutboxService outbox) {
        this.jdbc = jdbc;
        this.outbox = outbox;
    }

    @Transactional(readOnly = true)
    public VideoEpisodeDanmakuPage historyPage(long episodeId, String cursor, int requestedLimit) {
        return historyWindow(episodeId, cursor, requestedLimit, 0, Integer.MAX_VALUE);
    }

    @Transactional(readOnly = true)
    public VideoEpisodeDanmakuPage historyWindow(long episodeId, String cursor, int requestedLimit, long fromMs, long toMs) {
        if (fromMs < 0 || toMs <= fromMs || toMs > Integer.MAX_VALUE) throw new BusinessException(400, "弹幕时间范围无效");
        int limit = Math.max(1, Math.min(requestedLimit, MAX_HISTORY_PAGE_SIZE));
        Cursor decodedCursor = decodeCursor(cursor);
        String cursorPredicate = decodedCursor == null
                ? ""
                : " AND (d.video_time_ms, d.id) > (:cursorTimeMs, :cursorId)";
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("episodeId", episodeId)
                .addValue("fromMs", fromMs).addValue("toMs", toMs)
                .addValue("limit", limit + 1);
        if (decodedCursor != null) {
            parameters.addValue("cursorTimeMs", decodedCursor.videoTimeMs())
                    .addValue("cursorId", decodedCursor.id());
        }

        // 封禁账号发过的弹幕不再放出来（与作品、论坛同一条判定）
        String sql = """
                SELECT d.id, d.message_id, d.episode_id, d.user_id, d.video_time_ms, d.content_text, d.color, d.mode
                FROM message.danmaku d
                WHERE d.episode_id = :episodeId AND d.status = 'VISIBLE'
                    AND d.video_time_ms>=:fromMs AND d.video_time_ms<:toMs
                """ + "AND " + AUTHOR_IN_GOOD_STANDING + cursorPredicate
                + " ORDER BY d.video_time_ms ASC, d.id ASC LIMIT :limit";
        List<HistoryRow> rows = jdbc.query(sql, parameters, (rs, rowNumber) -> new HistoryRow(
                rs.getLong("video_time_ms"), rs.getLong("id"), new VideoEpisodeDanmakuView(
                        rs.getObject("message_id", UUID.class).toString(), Long.toString(rs.getLong("episode_id")),
                        nullableId(rs.getObject("user_id", Long.class)), rs.getString("content_text"),
                        rs.getInt("video_time_ms") / 1000.0d, rs.getString("color"), rs.getInt("mode")
                )));

        boolean hasMore = rows.size() > limit;
        List<HistoryRow> page = hasMore ? rows.subList(0, limit) : rows;
        String nextCursor = hasMore ? encodeCursor(page.getLast()) : null;
        return new VideoEpisodeDanmakuPage(page.stream().map(HistoryRow::view).toList(), nextCursor, hasMore);
    }

    @Transactional
    public VideoEpisodeDanmakuView save(long episodeId, long userId, VideoEpisodeDanmakuPayload payload) {
        String text = normalizeText(payload.getText());
        int videoTimeMs = (int) Math.round(payload.getTime() * 1000.0d);
        String color = normalizeColor(payload.getColor());
        int mode = payload.getMode() == null ? 0 : payload.getMode();
        UUID messageId = UUID.randomUUID();
        try {
            jdbc.update("""
                    INSERT INTO message.danmaku (
                        message_id, episode_id, user_id, video_time_ms, content_text, color, mode, status
                    ) VALUES (
                        :messageId, :episodeId, :userId, :videoTimeMs, :text, :color, :mode, 'VISIBLE'
                    )
                    """, new MapSqlParameterSource().addValue("messageId", messageId)
                    .addValue("episodeId", episodeId).addValue("userId", userId)
                    .addValue("videoTimeMs", videoTimeMs).addValue("text", text)
                    .addValue("color", color).addValue("mode", mode));
        } catch (DuplicateKeyException exception) {
            throw new BusinessException(409, "弹幕消息重复");
        } catch (org.springframework.dao.DataIntegrityViolationException exception) {
            throw new BusinessException(404, "视频分集不存在或弹幕参数无效");
        }
        VideoEpisodeDanmakuView saved = new VideoEpisodeDanmakuView(
                messageId.toString(), Long.toString(episodeId), Long.toString(userId),
                text, videoTimeMs / 1000.0d, color, mode
        );
        outbox.enqueue(
                "DANMAKU",
                messageId.toString(),
                RealtimeEventConsumer.DANMAKU_CREATED,
                new RealtimeEventPayloads.DanmakuCreated(episodeId, saved)
        );
        return saved;
    }

    private static String normalizeText(String value) {
        if (value == null) throw new BusinessException("弹幕内容不能为空");
        String normalized = FORBIDDEN.matcher(value.replaceAll("\\s+", " ").trim()).replaceAll("");
        if (normalized.isBlank()) throw new BusinessException("弹幕内容不能为空");
        String escaped = HtmlEscapeUtil.escape(normalized);
        if (escaped.length() > 200) throw new BusinessException("弹幕包含过多需要转义的字符");
        return escaped;
    }

    private static String normalizeColor(String value) {
        String color = value == null || value.isBlank() ? "#FFFFFF" : value.toUpperCase(Locale.ROOT);
        if (color.matches("^#[0-9A-F]{3}$")) {
            color = "#" + color.charAt(1) + color.charAt(1)
                    + color.charAt(2) + color.charAt(2) + color.charAt(3) + color.charAt(3);
        }
        if (!color.matches("^#[0-9A-F]{6}$")) throw new BusinessException("弹幕颜色格式无效");
        return color;
    }

    private static String nullableId(Long value) {
        return value == null ? null : Long.toString(value);
    }

    private static String encodeCursor(HistoryRow row) {
        String raw = row.videoTimeMs() + ":" + row.id();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    private static Cursor decodeCursor(String encoded) {
        if (encoded == null || encoded.isBlank()) return null;
        try {
            String raw = new String(Base64.getUrlDecoder().decode(encoded), StandardCharsets.UTF_8);
            String[] parts = raw.split(":", -1);
            if (parts.length != 2) throw new IllegalArgumentException();
            long videoTimeMs = Long.parseLong(parts[0]);
            long id = Long.parseLong(parts[1]);
            if (videoTimeMs < 0 || id <= 0) throw new IllegalArgumentException();
            return new Cursor(videoTimeMs, id);
        } catch (RuntimeException exception) {
            throw new BusinessException(400, "弹幕游标无效");
        }
    }

    private record Cursor(long videoTimeMs, long id) { }

    private record HistoryRow(long videoTimeMs, long id, VideoEpisodeDanmakuView view) { }
}
