package com.eypasoft.euframe.message.danmaku.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.utils.HtmlEscapeUtil;
import com.eypasoft.euframe.message.danmaku.adapter.in.web.dto.VideoEpisodeDanmakuPayload;
import com.eypasoft.euframe.message.danmaku.adapter.in.web.dto.VideoEpisodeDanmakuView;
import com.eypasoft.euframe.message.realtime.RealtimeEventConsumer;
import com.eypasoft.euframe.message.realtime.RealtimeEventPayloads;
import com.eypasoft.euframe.message.realtime.RealtimeOutboxService;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
public class VideoEpisodeDanmakuService {

    private static final java.util.regex.Pattern FORBIDDEN = java.util.regex.Pattern.compile(
            "[\\x00-\\x1F\\x7F-\\x9F\\u200B-\\u200F\\u202A-\\u202E\\u2066-\\u2069\\uFEFF]"
    );
    private final NamedParameterJdbcTemplate jdbc;
    private final RealtimeOutboxService outbox;

    public VideoEpisodeDanmakuService(NamedParameterJdbcTemplate jdbc, RealtimeOutboxService outbox) {
        this.jdbc = jdbc;
        this.outbox = outbox;
    }

    public List<VideoEpisodeDanmakuView> history(long episodeId) {
        return jdbc.query("""
                SELECT message_id, episode_id, user_id, video_time_ms, content_text, color, mode
                FROM message.danmaku
                WHERE episode_id = :episodeId AND status = 'VISIBLE'
                ORDER BY video_time_ms ASC, id ASC
                """, Map.of("episodeId", episodeId), (rs, rowNumber) -> new VideoEpisodeDanmakuView(
                rs.getObject("message_id", UUID.class).toString(), Long.toString(rs.getLong("episode_id")),
                nullableId(rs.getObject("user_id", Long.class)), rs.getString("content_text"),
                rs.getInt("video_time_ms") / 1000.0d, rs.getString("color"), rs.getInt("mode")
        ));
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
}
