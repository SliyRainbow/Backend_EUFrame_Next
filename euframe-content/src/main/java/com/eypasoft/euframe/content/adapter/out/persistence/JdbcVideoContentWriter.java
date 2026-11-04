package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** 视频作品的组成：video_article、分集（稳定 id 原位更新）与分集字幕。 */
final class JdbcVideoContentWriter {

    private final NamedParameterJdbcTemplate jdbc;
    private final JdbcContentTextAttachmentWriter textAttachments;

    JdbcVideoContentWriter(NamedParameterJdbcTemplate jdbc, JdbcContentTextAttachmentWriter textAttachments) {
        this.jdbc = jdbc;
        this.textAttachments = textAttachments;
    }

    void insert(long articleId, ContentArticleWriteModel.VideoWriteModel video) {
        jdbc.update("INSERT INTO content.video_article (article_id) VALUES (:articleId)", Map.of("articleId", articleId));
        for (ContentArticleWriteModel.VideoEpisodeWriteModel episode : video.episodes()) {
            if (episode.episodeId() != null) throw new BusinessException("创建文章时不能指定视频分集 ID");
            long episodeId = insertEpisode(articleId, episode);
            textAttachments.replaceSubtitles(episodeId, episode.subtitles());
        }
    }

    void replace(long articleId, ContentArticleWriteModel.VideoWriteModel video) {
        jdbc.getJdbcTemplate().execute("SET CONSTRAINTS content.uk_video_subtitle_language_asset DEFERRED");
        Set<Long> retained = video.episodes().stream().map(ContentArticleWriteModel.VideoEpisodeWriteModel::episodeId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        JdbcChildRows.deleteRemoved(jdbc, JdbcChildRows.Table.VIDEO_EPISODE, articleId, retained,
                "提交了不属于当前文章的视频分集 ID");
        if (!retained.isEmpty()) {
            jdbc.update("""
                    UPDATE content.video_episode
                    SET position = position + :offset
                    WHERE article_id = :articleId AND id IN (:ids)
                    """, new MapSqlParameterSource().addValue("offset", JdbcChildRows.TEMPORARY_POSITION_OFFSET)
                    .addValue("articleId", articleId).addValue("ids", retained));
        }

        for (ContentArticleWriteModel.VideoEpisodeWriteModel episode : video.episodes()) {
            long episodeId;
            if (episode.episodeId() == null) {
                episodeId = insertEpisode(articleId, episode);
            } else {
                episodeId = episode.episodeId();
                int updated = jdbc.update("""
                        UPDATE content.video_episode
                        SET title = :title, position = :position, video_asset_id = :videoAssetId,
                            poster_asset_id = :posterAssetId, duration_ms = :durationMs,
                            is_preview = :preview, updated_at = CURRENT_TIMESTAMP, version = version + 1
                        WHERE id = :episodeId AND article_id = :articleId
                        """, episodeParameters(articleId, episode).addValue("episodeId", episodeId));
                if (updated != 1) throw new BusinessException(409, "视频分集在编辑期间已发生变化");
            }
            textAttachments.replaceSubtitles(episodeId, episode.subtitles());
        }
        jdbc.getJdbcTemplate().execute("SET CONSTRAINTS content.uk_video_subtitle_language_asset IMMEDIATE");
    }

    private long insertEpisode(long articleId, ContentArticleWriteModel.VideoEpisodeWriteModel episode) {
        Long episodeId = jdbc.queryForObject("""
                INSERT INTO content.video_episode (
                    article_id, title, position, video_asset_id, poster_asset_id, duration_ms, is_preview
                ) VALUES (
                    :articleId, :title, :position, :videoAssetId, :posterAssetId, :durationMs, :preview
                ) RETURNING id
                """, episodeParameters(articleId, episode), Long.class);
        if (episodeId == null) throw new IllegalStateException("PostgreSQL did not return the video episode ID");
        return episodeId;
    }

    private MapSqlParameterSource episodeParameters(long articleId, ContentArticleWriteModel.VideoEpisodeWriteModel episode) {
        return new MapSqlParameterSource()
                .addValue("articleId", articleId).addValue("title", episode.title())
                .addValue("position", episode.position()).addValue("videoAssetId", episode.videoAssetId())
                .addValue("posterAssetId", episode.posterAssetId()).addValue("durationMs", episode.durationMs())
                .addValue("preview", episode.preview());
    }
}
