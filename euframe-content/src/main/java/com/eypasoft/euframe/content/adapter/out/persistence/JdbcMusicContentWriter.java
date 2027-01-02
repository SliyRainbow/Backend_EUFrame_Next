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
        List<ContentArticleWriteModel.MusicTrackWriteModel> tracks = music.tracks();
        for (ContentArticleWriteModel.MusicTrackWriteModel track : tracks) {
            if (track.trackId() != null) throw new BusinessException("创建文章时不能指定音乐曲目 ID");
        }
        if (tracks.isEmpty()) return;
        List<Long> trackIds = insertTracks(articleId, tracks);
        Map<Long, List<ContentArticleWriteModel.MusicLyricsWriteModel>> lyricsByTrack = new LinkedHashMap<>(tracks.size());
        for (int i = 0; i < tracks.size(); i++) {
            lyricsByTrack.put(trackIds.get(i), tracks.get(i).lyrics());
        }
        textAttachments.replaceLyricsBatch(lyricsByTrack, Set.copyOf(trackIds));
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
        List<ContentArticleWriteModel.MusicTrackWriteModel> newTracks = new ArrayList<>();
        List<ContentArticleWriteModel.MusicTrackWriteModel> retainedTracks = new ArrayList<>();
        for (ContentArticleWriteModel.MusicTrackWriteModel track : tracks) {
            if (track.trackId() == null) {
                newTracks.add(track);
            } else {
                retainedTracks.add(track);
            }
        }
        updateTracks(articleId, retainedTracks);
        List<Long> insertedIds = insertTracks(articleId, newTracks);
        Map<Long, List<ContentArticleWriteModel.MusicLyricsWriteModel>> lyricsByTrack = new LinkedHashMap<>(tracks.size());
        for (ContentArticleWriteModel.MusicTrackWriteModel track : retainedTracks) {
            lyricsByTrack.put(track.trackId(), track.lyrics());
        }
        for (int i = 0; i < newTracks.size(); i++) {
            lyricsByTrack.put(insertedIds.get(i), newTracks.get(i).lyrics());
        }
        textAttachments.replaceLyricsBatch(lyricsByTrack, Set.copyOf(insertedIds));
    }

    private MapSqlParameterSource headerParameters(long articleId, ContentArticleWriteModel.MusicWriteModel music) {
        return new MapSqlParameterSource().addValue("articleId", articleId)
                .addValue("albumTitle", music.albumTitle()).addValue("albumArtist", music.albumArtist())
                .addValue("releaseDate", music.releaseDate());
    }

    private List<Long> insertTracks(long articleId, List<ContentArticleWriteModel.MusicTrackWriteModel> tracks) {
        if (tracks.isEmpty()) return List.of();
        int size = tracks.size();
        String[] titles = new String[size];
        String[] artists = new String[size];
        Integer[] discNumbers = new Integer[size];
        Integer[] trackNumbers = new Integer[size];
        Integer[] positions = new Integer[size];
        Long[] audioAssetIds = new Long[size];
        Long[] coverAssetIds = new Long[size];
        Long[] durationMs = new Long[size];
        for (int i = 0; i < size; i++) {
            var track = tracks.get(i);
            titles[i] = track.title();
            artists[i] = track.artist();
            discNumbers[i] = track.discNumber();
            trackNumbers[i] = track.trackNumber();
            positions[i] = track.position();
            audioAssetIds[i] = track.audioAssetId();
            coverAssetIds[i] = track.coverAssetId();
            durationMs[i] = track.durationMs();
        }
        List<Long> trackIds = jdbc.queryForList("""
                INSERT INTO content.music_track (
                    article_id, title, artist, disc_number, track_number, position,
                    audio_asset_id, cover_asset_id, duration_ms
                )
                SELECT :articleId, u.title, u.artist, CAST(u.disc_number AS smallint),
                       CAST(u.track_number AS smallint), u.position,
                       u.audio_asset_id, u.cover_asset_id, u.duration_ms
                FROM unnest(
                    CAST(:titles AS text[]),
                    CAST(:artists AS text[]),
                    CAST(:discNumbers AS integer[]),
                    CAST(:trackNumbers AS integer[]),
                    CAST(:positions AS integer[]),
                    CAST(:audioAssetIds AS bigint[]),
                    CAST(:coverAssetIds AS bigint[]),
                    CAST(:durationMs AS bigint[])
                ) WITH ORDINALITY AS u(
                    title, artist, disc_number, track_number, position,
                    audio_asset_id, cover_asset_id, duration_ms, ord
                )
                ORDER BY u.ord
                RETURNING id
                """, new MapSqlParameterSource()
                .addValue("articleId", articleId)
                .addValue("titles", titles)
                .addValue("artists", artists)
                .addValue("discNumbers", discNumbers)
                .addValue("trackNumbers", trackNumbers)
                .addValue("positions", positions)
                .addValue("audioAssetIds", JdbcSqlArrays.bigintArray(audioAssetIds))
                .addValue("coverAssetIds", JdbcSqlArrays.bigintArray(coverAssetIds))
                .addValue("durationMs", JdbcSqlArrays.bigintArray(durationMs)), Long.class);
        if (trackIds.size() != size) {
            throw new IllegalStateException("PostgreSQL did not return all music track IDs");
        }
        return trackIds;
    }

    private void updateTracks(long articleId, List<ContentArticleWriteModel.MusicTrackWriteModel> tracks) {
        if (tracks.isEmpty()) return;
        MapSqlParameterSource[] rows = new MapSqlParameterSource[tracks.size()];
        for (int i = 0; i < tracks.size(); i++) {
            var track = tracks.get(i);
            rows[i] = trackParameters(articleId, track).addValue("trackId", track.trackId());
        }
        int[] updated = jdbc.batchUpdate("""
                UPDATE content.music_track
                SET title = :title, artist = :artist, disc_number = :discNumber,
                    track_number = :trackNumber, position = :position,
                    audio_asset_id = :audioAssetId, cover_asset_id = :coverAssetId,
                    duration_ms = :durationMs, updated_at = CURRENT_TIMESTAMP, version = version + 1
                WHERE id = :trackId AND article_id = :articleId
                """, rows);
        if (updated.length != rows.length) throw new BusinessException(409, "音乐曲目在编辑期间已发生变化");
        for (int count : updated) {
            if (count != 1) throw new BusinessException(409, "音乐曲目在编辑期间已发生变化");
        }
    }

    private MapSqlParameterSource trackParameters(long articleId, ContentArticleWriteModel.MusicTrackWriteModel track) {
        return new MapSqlParameterSource().addValue("articleId", articleId)
                .addValue("title", track.title()).addValue("artist", track.artist())
                .addValue("discNumber", track.discNumber()).addValue("trackNumber", track.trackNumber())
                .addValue("position", track.position()).addValue("audioAssetId", track.audioAssetId())
                .addValue("coverAssetId", track.coverAssetId()).addValue("durationMs", track.durationMs());
    }
}
