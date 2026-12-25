package com.eypasoft.euframe.content.danmaku.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.api.danmaku.VideoEpisodeDanmakuView;
import com.eypasoft.euframe.content.danmaku.application.port.out.VideoEpisodeDanmakuPersistencePort;
import com.eypasoft.euframe.user.api.AccountStandingSql;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

/**
 * 基于 JDBC 的视频分集弹幕持久化实现，读取时自动过滤异常状态账号发送的历史弹幕。
 */
@Repository
public class JdbcVideoEpisodeDanmakuAdapter implements VideoEpisodeDanmakuPersistencePort {
    private static final String AUTHOR_IN_GOOD_STANDING = AccountStandingSql.inGoodStanding("d.user_id");
    private final NamedParameterJdbcTemplate jdbc;

    public JdbcVideoEpisodeDanmakuAdapter(NamedParameterJdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    public List<HistoryRow> history(HistoryRequest request) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("episodeId", request.episodeId()).addValue("fromMs", request.fromMs())
                .addValue("toMs", request.toMs()).addValue("limit", request.limit());
        String cursorPredicate = "";
        if (request.cursor() != null) {
            parameters.addValue("cursorTimeMs", request.cursor().videoTimeMs()).addValue("cursorId", request.cursor().id());
            cursorPredicate = " AND (d.video_time_ms, d.id) > (:cursorTimeMs, :cursorId)";
        }
        String sql = """
                SELECT d.id, d.message_id, d.episode_id, d.user_id, d.video_time_ms, d.content_text, d.color, d.mode
                FROM message.danmaku d
                WHERE d.episode_id = :episodeId AND d.status = 'VISIBLE'
                    AND d.video_time_ms>=:fromMs AND d.video_time_ms<:toMs
                """ + "AND " + AUTHOR_IN_GOOD_STANDING + cursorPredicate
                + " ORDER BY d.video_time_ms ASC, d.id ASC LIMIT :limit";
        return jdbc.query(sql, parameters, (row, index) -> new HistoryRow(row.getLong("video_time_ms"), row.getLong("id"),
                new VideoEpisodeDanmakuView(row.getObject("message_id", UUID.class).toString(), Long.toString(row.getLong("episode_id")),
                        nullableId(row.getObject("user_id", Long.class)), row.getString("content_text"),
                        row.getInt("video_time_ms") / 1000.0d, row.getString("color"), row.getInt("mode"))));
    }

    @Override
    public void insert(NewDanmaku danmaku) {
        try {
            jdbc.update("""
                    INSERT INTO message.danmaku (
                        message_id, episode_id, user_id, video_time_ms, content_text, color, mode, status
                    ) VALUES (
                        :messageId, :episodeId, :userId, :videoTimeMs, :text, :color, :mode, 'VISIBLE'
                    )
                    """, new MapSqlParameterSource().addValue("messageId", danmaku.messageId())
                    .addValue("episodeId", danmaku.episodeId()).addValue("userId", danmaku.userId())
                    .addValue("videoTimeMs", danmaku.videoTimeMs()).addValue("text", danmaku.text())
                    .addValue("color", danmaku.color()).addValue("mode", danmaku.mode()));
        } catch (DuplicateKeyException exception) {
            throw new BusinessException(409, "弹幕消息重复");
        } catch (DataIntegrityViolationException exception) {
            throw new BusinessException(404, "视频分集不存在或弹幕参数无效");
        }
    }

    private static String nullableId(Long value) { return value == null ? null : Long.toString(value); }
}
