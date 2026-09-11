package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.content.domain.model.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public record ContentArticleWriteModel(
        ArticleType type,
        ArticleStatus status,
        ArticleVisibility visibility,
        String slug,
        String title,
        String summary,
        String sanitizedBodyHtml,
        Long coverAssetId,
        ContentRating rating,
        Instant publishedAt,
        List<String> tags,
        List<TaxonomyAssignment> taxonomy,
        TypedContentWriteModel content
) {
    public ContentArticleWriteModel {
        taxonomy = taxonomy == null ? List.of() : List.copyOf(taxonomy);
    }

    /** 一条文章↔子分类关联；dimensionId 由服务层从 termId 解析确定，供 article_taxonomy 的复合外键使用。 */
    public record TaxonomyAssignment(long dimensionId, long termId, int position) { }

    public sealed interface TypedContentWriteModel permits VideoWriteModel, MusicWriteModel { }

    public record VideoWriteModel(List<VideoEpisodeWriteModel> episodes) implements TypedContentWriteModel { }
    public record VideoEpisodeWriteModel(
            Long episodeId, String title, int position, long videoAssetId, Long posterAssetId, Long durationMs,
            boolean preview, List<VideoSubtitleWriteModel> subtitles
    ) {
        public VideoEpisodeWriteModel(
                String title, int position, long videoAssetId, Long posterAssetId, Long durationMs,
                boolean preview, List<VideoSubtitleWriteModel> subtitles
        ) {
            this(null, title, position, videoAssetId, posterAssetId, durationMs, preview, subtitles);
        }
    }
    public record VideoSubtitleWriteModel(
            long assetId, String languageTag, String label, SubtitleFormat format,
            boolean defaultSubtitle, int position
    ) { }

    public record MusicWriteModel(
            String albumTitle, String albumArtist, LocalDate releaseDate, List<MusicTrackWriteModel> tracks
    ) implements TypedContentWriteModel { }
    public record MusicTrackWriteModel(
            Long trackId, String title, String artist, int discNumber, int trackNumber, int position,
            long audioAssetId, Long coverAssetId, Long durationMs, List<MusicLyricsWriteModel> lyrics
    ) {
        public MusicTrackWriteModel(
                String title, String artist, int discNumber, int trackNumber, int position,
                long audioAssetId, Long coverAssetId, Long durationMs, List<MusicLyricsWriteModel> lyrics
        ) {
            this(null, title, artist, discNumber, trackNumber, position, audioAssetId, coverAssetId, durationMs, lyrics);
        }
    }
    public record MusicLyricsWriteModel(
            String languageTag, LyricsFormat format, String contentText, Long sourceAssetId,
            int offsetMs, boolean defaultLyrics
    ) { }
}
