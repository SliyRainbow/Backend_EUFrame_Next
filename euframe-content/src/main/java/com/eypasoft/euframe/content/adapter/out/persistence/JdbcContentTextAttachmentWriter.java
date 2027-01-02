package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel.MusicLyricsWriteModel;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel.VideoSubtitleWriteModel;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Synchronizes text attachments under the article's optimistic write lock. */
final class JdbcContentTextAttachmentWriter {
    private final NamedParameterJdbcTemplate jdbc;

    JdbcContentTextAttachmentWriter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    void replaceSubtitles(long episodeId, List<VideoSubtitleWriteModel> subtitles) {
        replaceSubtitlesBatch(Map.of(episodeId, subtitles), Set.of());
    }

    void replaceSubtitlesBatch(Map<Long, List<VideoSubtitleWriteModel>> subtitlesByEpisode, Set<Long> newEpisodeIds) {
        if (subtitlesByEpisode.isEmpty()) return;
        List<Long> retainedEpisodeIds = subtitlesByEpisode.keySet().stream()
                .filter(id -> !newEpisodeIds.contains(id))
                .toList();
        Map<Long, List<Long>> existingByEpisode = new HashMap<>();
        if (!retainedEpisodeIds.isEmpty()) {
            jdbc.query("SELECT episode_id, id FROM content.video_subtitle WHERE episode_id IN (:ids)",
                    Map.of("ids", retainedEpisodeIds), rs -> {
                        existingByEpisode.computeIfAbsent(rs.getLong("episode_id"), k -> new ArrayList<>())
                                .add(rs.getLong("id"));
                    });
        }
        List<Long> removed = new ArrayList<>();
        Set<Long> parentsResettingDefault = new HashSet<>();
        List<MapSqlParameterSource> inserts = new ArrayList<>();
        List<MapSqlParameterSource> updates = new ArrayList<>();
        for (var entry : subtitlesByEpisode.entrySet()) {
            long episodeId = entry.getKey();
            List<VideoSubtitleWriteModel> subtitles = entry.getValue();
            List<Long> existing = existingByEpisode.getOrDefault(episodeId, List.of());
            Set<Long> retained = retainedIds(existing,
                    subtitles.stream().map(VideoSubtitleWriteModel::subtitleId).toList(), "字幕");
            for (Long id : existing) {
                if (!retained.contains(id)) removed.add(id);
            }
            if (!retained.isEmpty()) {
                parentsResettingDefault.add(episodeId);
            }
            for (VideoSubtitleWriteModel subtitle : subtitles) {
                var parameters = new MapSqlParameterSource("episodeId", episodeId)
                        .addValue("subtitleId", subtitle.subtitleId()).addValue("assetId", subtitle.assetId())
                        .addValue("languageTag", subtitle.languageTag()).addValue("label", subtitle.label())
                        .addValue("format", subtitle.format().name()).addValue("defaultSubtitle", subtitle.defaultSubtitle())
                        .addValue("position", subtitle.position());
                if (subtitle.subtitleId() == null) {
                    inserts.add(parameters);
                } else {
                    updates.add(parameters);
                }
            }
        }
        if (!removed.isEmpty()) {
            jdbc.update("DELETE FROM content.video_subtitle WHERE id IN (:removed)", Map.of("removed", removed));
        }
        if (!parentsResettingDefault.isEmpty()) {
            // Release the partial default-language unique index before swapping defaults.
            jdbc.update("UPDATE content.video_subtitle SET is_default = false WHERE episode_id IN (:ids) AND is_default",
                    Map.of("ids", parentsResettingDefault));
        }
        if (!updates.isEmpty()) {
            int[] counts = jdbc.batchUpdate("""
                    UPDATE content.video_subtitle
                    SET asset_id = :assetId, language_tag = :languageTag, label = :label,
                        subtitle_format = :format, is_default = :defaultSubtitle, position = :position
                    WHERE id = :subtitleId AND episode_id = :episodeId
                    """, updates.toArray(MapSqlParameterSource[]::new));
            requireAllUpdated(counts, updates.size());
        }
        if (!inserts.isEmpty()) {
            jdbc.batchUpdate("""
                    INSERT INTO content.video_subtitle
                        (episode_id, asset_id, language_tag, label, subtitle_format, is_default, position)
                    VALUES (:episodeId, :assetId, :languageTag, :label, :format, :defaultSubtitle, :position)
                    """, inserts.toArray(MapSqlParameterSource[]::new));
        }
    }

    void replaceLyrics(long trackId, List<MusicLyricsWriteModel> lyrics) {
        replaceLyricsBatch(Map.of(trackId, lyrics), Set.of());
    }

    void replaceLyricsBatch(Map<Long, List<MusicLyricsWriteModel>> lyricsByTrack, Set<Long> newTrackIds) {
        if (lyricsByTrack.isEmpty()) return;
        List<Long> retainedTrackIds = lyricsByTrack.keySet().stream()
                .filter(id -> !newTrackIds.contains(id))
                .toList();
        Map<Long, List<Long>> existingByTrack = new HashMap<>();
        if (!retainedTrackIds.isEmpty()) {
            jdbc.query("SELECT track_id, id FROM content.music_lyrics WHERE track_id IN (:ids)",
                    Map.of("ids", retainedTrackIds), rs -> {
                        existingByTrack.computeIfAbsent(rs.getLong("track_id"), k -> new ArrayList<>())
                                .add(rs.getLong("id"));
                    });
        }
        List<Long> removed = new ArrayList<>();
        Set<Long> parentsResettingDefault = new HashSet<>();
        List<MapSqlParameterSource> inserts = new ArrayList<>();
        List<MapSqlParameterSource> updates = new ArrayList<>();
        for (var entry : lyricsByTrack.entrySet()) {
            long trackId = entry.getKey();
            List<MusicLyricsWriteModel> lyrics = entry.getValue();
            List<Long> existing = existingByTrack.getOrDefault(trackId, List.of());
            Set<Long> retained = retainedIds(existing,
                    lyrics.stream().map(MusicLyricsWriteModel::lyricsId).toList(), "歌词");
            for (Long id : existing) {
                if (!retained.contains(id)) removed.add(id);
            }
            if (!retained.isEmpty()) {
                parentsResettingDefault.add(trackId);
            }
            for (MusicLyricsWriteModel item : lyrics) {
                var parameters = new MapSqlParameterSource("trackId", trackId)
                        .addValue("lyricsId", item.lyricsId()).addValue("languageTag", item.languageTag())
                        .addValue("format", item.format().name()).addValue("contentText", item.contentText())
                        .addValue("sourceAssetId", item.sourceAssetId()).addValue("offsetMs", item.offsetMs())
                        .addValue("defaultLyrics", item.defaultLyrics());
                if (item.lyricsId() == null) {
                    inserts.add(parameters);
                } else {
                    updates.add(parameters);
                }
            }
        }
        if (!removed.isEmpty()) {
            jdbc.update("DELETE FROM content.music_lyrics WHERE id IN (:removed)", Map.of("removed", removed));
        }
        if (!parentsResettingDefault.isEmpty()) {
            jdbc.update("UPDATE content.music_lyrics SET is_default = false WHERE track_id IN (:ids) AND is_default",
                    Map.of("ids", parentsResettingDefault));
        }
        if (!updates.isEmpty()) {
            int[] counts = jdbc.batchUpdate("""
                    UPDATE content.music_lyrics
                    SET language_tag = :languageTag, lyrics_format = :format, content_text = :contentText,
                        source_asset_id = :sourceAssetId, offset_ms = :offsetMs, is_default = :defaultLyrics,
                        updated_at = CURRENT_TIMESTAMP
                    WHERE id = :lyricsId AND track_id = :trackId
                    """, updates.toArray(MapSqlParameterSource[]::new));
            requireAllUpdated(counts, updates.size());
        }
        if (!inserts.isEmpty()) {
            jdbc.batchUpdate("""
                    INSERT INTO content.music_lyrics
                        (track_id, language_tag, lyrics_format, content_text, source_asset_id, offset_ms, is_default)
                    VALUES (:trackId, :languageTag, :format, :contentText, :sourceAssetId, :offsetMs, :defaultLyrics)
                    """, inserts.toArray(MapSqlParameterSource[]::new));
        }
    }

    private static Set<Long> retainedIds(List<Long> existing, List<Long> submitted, String field) {
        Set<Long> available = new HashSet<>(existing);
        Set<Long> retained = new HashSet<>();
        for (Long id : submitted) {
            if (id != null && (!available.contains(id) || !retained.add(id))) {
                throw new BusinessException("提交了重复或不属于当前子项的" + field + " ID");
            }
        }
        return retained;
    }

    private static void requireAllUpdated(int[] counts, int expected) {
        if (counts.length != expected) throw new BusinessException(409, "字幕或歌词在编辑期间已发生变化");
        for (int count : counts) {
            if (count != 1) throw new BusinessException(409, "字幕或歌词在编辑期间已发生变化");
        }
    }
}
