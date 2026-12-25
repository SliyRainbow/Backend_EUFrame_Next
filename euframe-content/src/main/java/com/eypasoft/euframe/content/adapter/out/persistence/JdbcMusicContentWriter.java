package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** 音乐作品的组成：music_article 专辑文字、曲目（稳定 id 原位更新）与曲目歌词。 */
final class JdbcMusicContentWriter {

    private final NamedParameterJdbcTemplate jdbc;
    private final JdbcContentTextAttachmentWriter textAttachments;

    JdbcMusicContentWriter(NamedParameterJdbcTemplate jdbc, JdbcContentTextAttachmentWriter textAttachments) {
        this.jdbc = jdbc;
        this.textAttachments = textAttachments;
    }

    void insert(long articleId, ContentArticleWriteModel.MusicWriteModel music) {
        jdbc.update("""
                INSERT INTO content.music_article (article_id, album_title, album_artist, release_date)
                VALUES (:articleId, :albumTitle, :albumArtist, :releaseDate)
                """, headerParameters(articleId, music));
        for (ContentArticleWriteModel.MusicTrackWriteModel track : music.tracks()) {
            if (track.trackId() != null) throw new BusinessException("创建文章时不能指定音乐曲目 ID");
            long trackId = insertTrack(articleId, track);
            textAttachments.replaceLyrics(trackId, track.lyrics());
        }
    }

    void replace(long articleId, ContentArticleWriteModel.MusicWriteModel music) {
        jdbc.update("""
                UPDATE content.music_article
                SET album_title = :albumTitle, album_artist = :albumArtist, release_date = :releaseDate
                WHERE article_id = :articleId
                """, headerParameters(articleId, music));
        replaceTracks(articleId, music.tracks());
    }

    void replaceTracks(long articleId, List<ContentArticleWriteModel.MusicTrackWriteModel> tracks) {
        Set<Long> retained = tracks.stream().map(ContentArticleWriteModel.MusicTrackWriteModel::trackId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        JdbcChildRows.deleteRemoved(jdbc, JdbcChildRows.Table.MUSIC_TRACK, articleId, retained,
                "提交了不属于当前文章的音乐曲目 ID");
        if (!retained.isEmpty()) {
            // 除了 position，(article_id, disc_number, track_number) 也唯一：保留曲目一并挪到一张临时碟上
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
                    """, new MapSqlParameterSource().addValue("offset", JdbcChildRows.TEMPORARY_POSITION_OFFSET)
                    .addValue("articleId", articleId).addValue("ids", retained));
        }
        for (ContentArticleWriteModel.MusicTrackWriteModel track : tracks) {
            long trackId;
            if (track.trackId() == null) {
                trackId = insertTrack(articleId, track);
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
            textAttachments.replaceLyrics(trackId, track.lyrics());
        }
    }

    private MapSqlParameterSource headerParameters(long articleId, ContentArticleWriteModel.MusicWriteModel music) {
        return new MapSqlParameterSource().addValue("articleId", articleId)
                .addValue("albumTitle", music.albumTitle()).addValue("albumArtist", music.albumArtist())
                .addValue("releaseDate", music.releaseDate());
    }

    private long insertTrack(long articleId, ContentArticleWriteModel.MusicTrackWriteModel track) {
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
}
