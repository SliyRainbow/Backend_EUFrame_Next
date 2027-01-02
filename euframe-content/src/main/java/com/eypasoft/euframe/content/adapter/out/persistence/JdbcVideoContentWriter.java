package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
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
        List<ContentArticleWriteModel.VideoEpisodeWriteModel> episodes = video.episodes();
        for (ContentArticleWriteModel.VideoEpisodeWriteModel episode : episodes) {
            if (episode.episodeId() != null) throw new BusinessException("创建文章时不能指定视频分集 ID");
        }
        if (episodes.isEmpty()) return;
        List<Long> episodeIds = insertEpisodes(articleId, episodes);
        Map<Long, List<ContentArticleWriteModel.VideoSubtitleWriteModel>> subtitlesByEpisode =
                new LinkedHashMap<>(episodes.size());
        for (int i = 0; i < episodes.size(); i++) {
            subtitlesByEpisode.put(episodeIds.get(i), episodes.get(i).subtitles());
        }
        textAttachments.replaceSubtitlesBatch(subtitlesByEpisode, Set.copyOf(episodeIds));
    }

    void replace(long articleId, ContentArticleWriteModel.VideoWriteModel video) {
        jdbc.getJdbcTemplate().execute("SET CONSTRAINTS content.uk_video_subtitle_language_asset DEFERRED");
        List<ContentArticleWriteModel.VideoEpisodeWriteModel> episodes = video.episodes();
        Set<Long> retained = episodes.stream().map(ContentArticleWriteModel.VideoEpisodeWriteModel::episodeId)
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

        List<ContentArticleWriteModel.VideoEpisodeWriteModel> newEpisodes = new ArrayList<>();
        List<ContentArticleWriteModel.VideoEpisodeWriteModel> retainedEpisodes = new ArrayList<>();
        for (ContentArticleWriteModel.VideoEpisodeWriteModel episode : episodes) {
            if (episode.episodeId() == null) {
                newEpisodes.add(episode);
            } else {
                retainedEpisodes.add(episode);
            }
        }
        updateEpisodes(articleId, retainedEpisodes);
        List<Long> insertedIds = insertEpisodes(articleId, newEpisodes);
        Map<Long, List<ContentArticleWriteModel.VideoSubtitleWriteModel>> subtitlesByEpisode =
                new LinkedHashMap<>(episodes.size());
        for (ContentArticleWriteModel.VideoEpisodeWriteModel episode : retainedEpisodes) {
            subtitlesByEpisode.put(episode.episodeId(), episode.subtitles());
        }
        for (int i = 0; i < newEpisodes.size(); i++) {
            subtitlesByEpisode.put(insertedIds.get(i), newEpisodes.get(i).subtitles());
        }
        textAttachments.replaceSubtitlesBatch(subtitlesByEpisode, Set.copyOf(insertedIds));
        jdbc.getJdbcTemplate().execute("SET CONSTRAINTS content.uk_video_subtitle_language_asset IMMEDIATE");
    }

    private List<Long> insertEpisodes(long articleId, List<ContentArticleWriteModel.VideoEpisodeWriteModel> episodes) {
        if (episodes.isEmpty()) return List.of();
        int size = episodes.size();
        String[] titles = new String[size];
        Integer[] positions = new Integer[size];
        Long[] videoAssetIds = new Long[size];
        Long[] posterAssetIds = new Long[size];
        Long[] durationMs = new Long[size];
        for (int i = 0; i < size; i++) {
            var episode = episodes.get(i);
            titles[i] = episode.title();
            positions[i] = episode.position();
            videoAssetIds[i] = episode.videoAssetId();
            posterAssetIds[i] = episode.posterAssetId();
            durationMs[i] = episode.durationMs();
        }
        List<Long> episodeIds = jdbc.queryForList("""
                INSERT INTO content.video_episode (
                    article_id, title, position, video_asset_id, poster_asset_id, duration_ms
                )
                SELECT :articleId, u.title, u.position, u.video_asset_id, u.poster_asset_id, u.duration_ms
                FROM unnest(
                    CAST(:titles AS text[]),
                    CAST(:positions AS integer[]),
                    CAST(:videoAssetIds AS bigint[]),
                    CAST(:posterAssetIds AS bigint[]),
                    CAST(:durationMs AS bigint[])
                ) WITH ORDINALITY AS u(
                    title, position, video_asset_id, poster_asset_id, duration_ms, ord
                )
                ORDER BY u.ord
                RETURNING id
                """, new MapSqlParameterSource()
                .addValue("articleId", articleId)
                .addValue("titles", titles)
                .addValue("positions", positions)
                .addValue("videoAssetIds", JdbcSqlArrays.bigintArray(videoAssetIds))
                .addValue("posterAssetIds", JdbcSqlArrays.bigintArray(posterAssetIds))
                .addValue("durationMs", JdbcSqlArrays.bigintArray(durationMs)), Long.class);
        if (episodeIds.size() != size) {
            throw new IllegalStateException("PostgreSQL did not return all video episode IDs");
        }
        return episodeIds;
    }

    private void updateEpisodes(long articleId, List<ContentArticleWriteModel.VideoEpisodeWriteModel> episodes) {
        if (episodes.isEmpty()) return;
        MapSqlParameterSource[] rows = new MapSqlParameterSource[episodes.size()];
        for (int i = 0; i < episodes.size(); i++) {
            var episode = episodes.get(i);
            rows[i] = episodeParameters(articleId, episode).addValue("episodeId", episode.episodeId());
        }
        int[] updated = jdbc.batchUpdate("""
                UPDATE content.video_episode
                SET title = :title, position = :position, video_asset_id = :videoAssetId,
                    poster_asset_id = :posterAssetId, duration_ms = :durationMs,
                    updated_at = CURRENT_TIMESTAMP, version = version + 1
                WHERE id = :episodeId AND article_id = :articleId
                """, rows);
        if (updated.length != rows.length) throw new BusinessException(409, "视频分集在编辑期间已发生变化");
        for (int count : updated) {
            if (count != 1) throw new BusinessException(409, "视频分集在编辑期间已发生变化");
        }
    }

    private MapSqlParameterSource episodeParameters(long articleId, ContentArticleWriteModel.VideoEpisodeWriteModel episode) {
        return new MapSqlParameterSource()
                .addValue("articleId", articleId).addValue("title", episode.title())
                .addValue("position", episode.position()).addValue("videoAssetId", episode.videoAssetId())
                .addValue("posterAssetId", episode.posterAssetId()).addValue("durationMs", episode.durationMs());
    }
}
