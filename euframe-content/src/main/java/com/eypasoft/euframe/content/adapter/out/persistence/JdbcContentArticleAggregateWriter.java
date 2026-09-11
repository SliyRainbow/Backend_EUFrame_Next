package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

final class JdbcContentArticleAggregateWriter {

    private static final int TEMPORARY_POSITION_OFFSET = 1_000_000_000;
    private final NamedParameterJdbcTemplate jdbc;

    JdbcContentArticleAggregateWriter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    void writeNew(long articleId, ContentArticleWriteModel model) {
        writeTags(articleId, model.tags());
        writeTaxonomy(articleId, model.type(), model.taxonomy());
        switch (model.content()) {
            case ContentArticleWriteModel.VideoWriteModel video -> insertVideo(articleId, video);
            case ContentArticleWriteModel.MusicWriteModel music -> insertMusic(articleId, music);
        }
    }

    void replace(long articleId, ContentArticleWriteModel model) {
        jdbc.update("DELETE FROM content.article_tag WHERE article_id = :articleId", Map.of("articleId", articleId));
        writeTags(articleId, model.tags());
        jdbc.update("DELETE FROM content.article_taxonomy WHERE article_id = :articleId", Map.of("articleId", articleId));
        writeTaxonomy(articleId, model.type(), model.taxonomy());
        switch (model.content()) {
            case ContentArticleWriteModel.VideoWriteModel video -> replaceVideo(articleId, video);
            case ContentArticleWriteModel.MusicWriteModel music -> replaceMusic(articleId, music);
        }
    }

    private void writeTaxonomy(
            long articleId, ArticleType type, List<ContentArticleWriteModel.TaxonomyAssignment> assignments
    ) {
        for (ContentArticleWriteModel.TaxonomyAssignment assignment : assignments) {
            jdbc.update("""
                    INSERT INTO content.article_taxonomy (article_id, article_type, dimension_id, term_id, position)
                    VALUES (:articleId, :articleType, :dimensionId, :termId, :position)
                    """, new MapSqlParameterSource()
                    .addValue("articleId", articleId)
                    .addValue("articleType", type.name())
                    .addValue("dimensionId", assignment.dimensionId())
                    .addValue("termId", assignment.termId())
                    .addValue("position", assignment.position()));
        }
    }

    private void writeTags(long articleId, List<String> tags) {
        for (int position = 0; position < tags.size(); position++) {
            String name = tags.get(position);
            String normalized = name.toLowerCase(Locale.ROOT);
            Long tagId = jdbc.queryForObject("""
                    INSERT INTO content.tag (name, normalized_name)
                    VALUES (:name, :normalized)
                    ON CONFLICT (normalized_name) DO UPDATE SET name = EXCLUDED.name
                    RETURNING id
                    """, Map.of("name", name, "normalized", normalized), Long.class);
            jdbc.update("""
                    INSERT INTO content.article_tag (article_id, tag_id, position)
                    VALUES (:articleId, :tagId, :position)
                    """, Map.of("articleId", articleId, "tagId", tagId, "position", position));
        }
    }

    private void insertVideo(long articleId, ContentArticleWriteModel.VideoWriteModel video) {
        jdbc.update("INSERT INTO content.video_article (article_id) VALUES (:articleId)", Map.of("articleId", articleId));
        for (ContentArticleWriteModel.VideoEpisodeWriteModel episode : video.episodes()) {
            if (episode.episodeId() != null) throw new BusinessException("创建文章时不能指定视频分集 ID");
            long episodeId = insertVideoEpisode(articleId, episode);
            replaceSubtitles(episodeId, episode.subtitles());
        }
    }

    private void replaceVideo(long articleId, ContentArticleWriteModel.VideoWriteModel video) {
        Set<Long> existing = new HashSet<>(jdbc.queryForList(
                "SELECT id FROM content.video_episode WHERE article_id = :articleId",
                Map.of("articleId", articleId), Long.class
        ));
        Set<Long> retained = video.episodes().stream().map(ContentArticleWriteModel.VideoEpisodeWriteModel::episodeId)
                .filter(java.util.Objects::nonNull).collect(java.util.stream.Collectors.toSet());
        if (!existing.containsAll(retained)) throw new BusinessException("提交了不属于当前文章的视频分集 ID");

        Set<Long> removed = new HashSet<>(existing);
        removed.removeAll(retained);
        if (!removed.isEmpty()) {
            jdbc.update("DELETE FROM content.video_episode WHERE article_id = :articleId AND id IN (:ids)",
                    new MapSqlParameterSource().addValue("articleId", articleId).addValue("ids", removed));
        }
        if (!retained.isEmpty()) {
            jdbc.update("""
                    UPDATE content.video_episode
                    SET position = position + :offset
                    WHERE article_id = :articleId AND id IN (:ids)
                    """, new MapSqlParameterSource().addValue("offset", TEMPORARY_POSITION_OFFSET)
                    .addValue("articleId", articleId).addValue("ids", retained));
        }

        for (ContentArticleWriteModel.VideoEpisodeWriteModel episode : video.episodes()) {
            long episodeId;
            if (episode.episodeId() == null) {
                episodeId = insertVideoEpisode(articleId, episode);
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
            replaceSubtitles(episodeId, episode.subtitles());
        }
    }

    private long insertVideoEpisode(long articleId, ContentArticleWriteModel.VideoEpisodeWriteModel episode) {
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

    private void replaceSubtitles(long episodeId, List<ContentArticleWriteModel.VideoSubtitleWriteModel> subtitles) {
        jdbc.update("DELETE FROM content.video_subtitle WHERE episode_id = :episodeId", Map.of("episodeId", episodeId));
        for (ContentArticleWriteModel.VideoSubtitleWriteModel subtitle : subtitles) {
            jdbc.update("""
                    INSERT INTO content.video_subtitle (
                        episode_id, asset_id, language_tag, label, subtitle_format, is_default, position
                    ) VALUES (
                        :episodeId, :assetId, :languageTag, :label, :format, :defaultSubtitle, :position
                    )
                    """, new MapSqlParameterSource()
                    .addValue("episodeId", episodeId).addValue("assetId", subtitle.assetId())
                    .addValue("languageTag", subtitle.languageTag()).addValue("label", subtitle.label())
                    .addValue("format", subtitle.format().name()).addValue("defaultSubtitle", subtitle.defaultSubtitle())
                    .addValue("position", subtitle.position()));
        }
    }

    private void insertMusic(long articleId, ContentArticleWriteModel.MusicWriteModel music) {
        insertMusicHeader(articleId, music);
        for (ContentArticleWriteModel.MusicTrackWriteModel track : music.tracks()) {
            if (track.trackId() != null) throw new BusinessException("创建文章时不能指定音乐曲目 ID");
            long trackId = insertMusicTrack(articleId, track);
            replaceLyrics(trackId, track.lyrics());
        }
    }

    private void replaceMusic(long articleId, ContentArticleWriteModel.MusicWriteModel music) {
        jdbc.update("""
                UPDATE content.music_article
                SET album_title = :albumTitle, album_artist = :albumArtist, release_date = :releaseDate
                WHERE article_id = :articleId
                """, headerParameters(articleId, music));
        Set<Long> existing = new HashSet<>(jdbc.queryForList(
                "SELECT id FROM content.music_track WHERE article_id = :articleId",
                Map.of("articleId", articleId), Long.class
        ));
        Set<Long> retained = music.tracks().stream().map(ContentArticleWriteModel.MusicTrackWriteModel::trackId)
                .filter(java.util.Objects::nonNull).collect(java.util.stream.Collectors.toSet());
        if (!existing.containsAll(retained)) throw new BusinessException("提交了不属于当前文章的音乐曲目 ID");
        Set<Long> removed = new HashSet<>(existing);
        removed.removeAll(retained);
        if (!removed.isEmpty()) {
            jdbc.update("DELETE FROM content.music_track WHERE article_id = :articleId AND id IN (:ids)",
                    new MapSqlParameterSource().addValue("articleId", articleId).addValue("ids", removed));
        }
        if (!retained.isEmpty()) {
            jdbc.update("""
                    WITH ranked AS (
                        SELECT id, row_number() OVER (ORDER BY id) AS temporary_track
                        FROM content.music_track
                        WHERE article_id = :articleId AND id IN (:ids)
                    )
                    UPDATE content.music_track AS track
                    SET position = track.position + :offset,
                        disc_number = 30000,
                        track_number = CAST(ranked.temporary_track AS smallint)
                    FROM ranked
                    WHERE track.id = ranked.id
                    """, new MapSqlParameterSource().addValue("offset", TEMPORARY_POSITION_OFFSET)
                    .addValue("articleId", articleId).addValue("ids", retained));
        }
        for (ContentArticleWriteModel.MusicTrackWriteModel track : music.tracks()) {
            long trackId;
            if (track.trackId() == null) {
                trackId = insertMusicTrack(articleId, track);
            } else {
                trackId = track.trackId();
                int updated = jdbc.update("""
                        UPDATE content.music_track
                        SET title = :title, artist = :artist, disc_number = :discNumber,
                            track_number = :trackNumber, position = :position,
                            audio_asset_id = :audioAssetId, cover_asset_id = :coverAssetId,
                            duration_ms = :durationMs, updated_at = CURRENT_TIMESTAMP, version = version + 1
                        WHERE id = :trackId AND article_id = :articleId
                        """, trackParameters(articleId, track).addValue("trackId", trackId));
                if (updated != 1) throw new BusinessException(409, "音乐曲目在编辑期间已发生变化");
            }
            replaceLyrics(trackId, track.lyrics());
        }
    }

    private void insertMusicHeader(long articleId, ContentArticleWriteModel.MusicWriteModel music) {
        jdbc.update("""
                INSERT INTO content.music_article (article_id, album_title, album_artist, release_date)
                VALUES (:articleId, :albumTitle, :albumArtist, :releaseDate)
                """, headerParameters(articleId, music));
    }

    private MapSqlParameterSource headerParameters(long articleId, ContentArticleWriteModel.MusicWriteModel music) {
        return new MapSqlParameterSource().addValue("articleId", articleId)
                .addValue("albumTitle", music.albumTitle()).addValue("albumArtist", music.albumArtist())
                .addValue("releaseDate", music.releaseDate());
    }

    private long insertMusicTrack(long articleId, ContentArticleWriteModel.MusicTrackWriteModel track) {
        Long trackId = jdbc.queryForObject("""
                INSERT INTO content.music_track (
                    article_id, title, artist, disc_number, track_number, position,
                    audio_asset_id, cover_asset_id, duration_ms
                ) VALUES (
                    :articleId, :title, :artist, :discNumber, :trackNumber, :position,
                    :audioAssetId, :coverAssetId, :durationMs
                ) RETURNING id
                """, trackParameters(articleId, track), Long.class);
        if (trackId == null) throw new IllegalStateException("PostgreSQL did not return the music track ID");
        return trackId;
    }

    private MapSqlParameterSource trackParameters(long articleId, ContentArticleWriteModel.MusicTrackWriteModel track) {
        return new MapSqlParameterSource().addValue("articleId", articleId)
                .addValue("title", track.title()).addValue("artist", track.artist())
                .addValue("discNumber", track.discNumber()).addValue("trackNumber", track.trackNumber())
                .addValue("position", track.position()).addValue("audioAssetId", track.audioAssetId())
                .addValue("coverAssetId", track.coverAssetId()).addValue("durationMs", track.durationMs());
    }

    private void replaceLyrics(long trackId, List<ContentArticleWriteModel.MusicLyricsWriteModel> lyrics) {
        jdbc.update("DELETE FROM content.music_lyrics WHERE track_id = :trackId", Map.of("trackId", trackId));
        for (ContentArticleWriteModel.MusicLyricsWriteModel item : lyrics) {
            jdbc.update("""
                    INSERT INTO content.music_lyrics (
                        track_id, language_tag, lyrics_format, content_text,
                        source_asset_id, offset_ms, is_default
                    ) VALUES (
                        :trackId, :languageTag, :format, :contentText,
                        :sourceAssetId, :offsetMs, :defaultLyrics
                    )
                    """, new MapSqlParameterSource().addValue("trackId", trackId)
                    .addValue("languageTag", item.languageTag()).addValue("format", item.format().name())
                    .addValue("contentText", item.contentText()).addValue("sourceAssetId", item.sourceAssetId())
                    .addValue("offsetMs", item.offsetMs()).addValue("defaultLyrics", item.defaultLyrics()));
        }
    }
}
