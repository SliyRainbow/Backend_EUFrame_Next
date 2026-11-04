package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel.MusicLyricsWriteModel;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel.VideoSubtitleWriteModel;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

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
        List<Long> existing = jdbc.queryForList("SELECT id FROM content.video_subtitle WHERE episode_id = :id",
                Map.of("id", episodeId), Long.class);
        Set<Long> retained = retainedIds(existing,
                subtitles.stream().map(VideoSubtitleWriteModel::subtitleId).toList(), "字幕");
        List<Long> removed = existing.stream().filter(id -> !retained.contains(id)).toList();
        var parent = new MapSqlParameterSource("id", episodeId).addValue("removed", removed);
        if (!removed.isEmpty()) {
            jdbc.update("DELETE FROM content.video_subtitle WHERE episode_id = :id AND id IN (:removed)", parent);
        }
        if (!retained.isEmpty()) {
            // Release the partial default-language unique index before swapping defaults.
            jdbc.update("UPDATE content.video_subtitle SET is_default = false WHERE episode_id = :id AND is_default", parent);
        }
        for (VideoSubtitleWriteModel subtitle : subtitles) {
            var parameters = new MapSqlParameterSource("episodeId", episodeId)
                    .addValue("subtitleId", subtitle.subtitleId()).addValue("assetId", subtitle.assetId())
                    .addValue("languageTag", subtitle.languageTag()).addValue("label", subtitle.label())
                    .addValue("format", subtitle.format().name()).addValue("defaultSubtitle", subtitle.defaultSubtitle())
                    .addValue("position", subtitle.position());
            if (subtitle.subtitleId() == null) {
                jdbc.update("""
                        INSERT INTO content.video_subtitle
                            (episode_id, asset_id, language_tag, label, subtitle_format, is_default, position)
                        VALUES (:episodeId, :assetId, :languageTag, :label, :format, :defaultSubtitle, :position)
                        """, parameters);
            } else {
                requireUpdated(jdbc.update("""
                        UPDATE content.video_subtitle
                        SET asset_id = :assetId, language_tag = :languageTag, label = :label,
                            subtitle_format = :format, is_default = :defaultSubtitle, position = :position
                        WHERE id = :subtitleId AND episode_id = :episodeId
                        """, parameters));
            }
        }
    }

    void replaceLyrics(long trackId, List<MusicLyricsWriteModel> lyrics) {
        List<Long> existing = jdbc.queryForList("SELECT id FROM content.music_lyrics WHERE track_id = :id",
                Map.of("id", trackId), Long.class);
        Set<Long> retained = retainedIds(existing,
                lyrics.stream().map(MusicLyricsWriteModel::lyricsId).toList(), "歌词");
        List<Long> removed = existing.stream().filter(id -> !retained.contains(id)).toList();
        var parent = new MapSqlParameterSource("id", trackId).addValue("removed", removed);
        if (!removed.isEmpty()) {
            jdbc.update("DELETE FROM content.music_lyrics WHERE track_id = :id AND id IN (:removed)", parent);
        }
        if (!retained.isEmpty()) {
            jdbc.update("UPDATE content.music_lyrics SET is_default = false WHERE track_id = :id AND is_default", parent);
        }
        for (MusicLyricsWriteModel item : lyrics) {
            var parameters = new MapSqlParameterSource("trackId", trackId)
                    .addValue("lyricsId", item.lyricsId()).addValue("languageTag", item.languageTag())
                    .addValue("format", item.format().name()).addValue("contentText", item.contentText())
                    .addValue("sourceAssetId", item.sourceAssetId()).addValue("offsetMs", item.offsetMs())
                    .addValue("defaultLyrics", item.defaultLyrics());
            if (item.lyricsId() == null) {
                jdbc.update("""
                        INSERT INTO content.music_lyrics
                            (track_id, language_tag, lyrics_format, content_text, source_asset_id, offset_ms, is_default)
                        VALUES (:trackId, :languageTag, :format, :contentText, :sourceAssetId, :offsetMs, :defaultLyrics)
                        """, parameters);
            } else {
                requireUpdated(jdbc.update("""
                        UPDATE content.music_lyrics
                        SET language_tag = :languageTag, lyrics_format = :format, content_text = :contentText,
                            source_asset_id = :sourceAssetId, offset_ms = :offsetMs, is_default = :defaultLyrics,
                            updated_at = CURRENT_TIMESTAMP
                        WHERE id = :lyricsId AND track_id = :trackId
                        """, parameters));
            }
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

    private static void requireUpdated(int count) {
        if (count != 1) throw new BusinessException(409, "字幕或歌词在编辑期间已发生变化");
    }
}
