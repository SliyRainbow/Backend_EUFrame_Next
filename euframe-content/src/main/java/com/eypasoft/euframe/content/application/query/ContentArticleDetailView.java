package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.domain.model.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public record ContentArticleDetailView(
        String id,
        String authorId,
        ArticleType type,
        ArticleStatus status,
        ArticleVisibility visibility,
        String slug,
        String title,
        String summary,
        String bodyHtml,
        ContentRating rating,
        Instant publishedAt,
        Instant updatedAt,
        long version,
        List<String> tags,
        List<TaxonomyView> taxonomy,
        MediaSourceView cover,
        AuthorView author,
        StatisticsView stats,
        TypedContentView content
) {
    /** 文章已关联的一个子分类（含维度与子分类的双语名）；termId 供编辑器回填，key 供前台跳筛选。 */
    public record TaxonomyView(
            String dimensionKey,
            String dimensionNameZh,
            String dimensionNameEn,
            String termId,
            String termKey,
            String termNameZh,
            String termNameEn
    ) { }

    public record MediaSourceView(
            String id,
            String url,
            String mimeType,
            long byteSize,
            Long durationMs,
            Integer width,
            Integer height
    ) { }

    public record AuthorView(String id, String displayName, String avatarUrl) { }
    public record StatisticsView(long views, long likes, long comments, long favorites) { }

    public sealed interface TypedContentView permits VideoContentView, MusicContentView, LiteratureContentView, GalleryContentView, GameContentView { }

    public record VideoContentView(String kind, List<VideoEpisodeView> episodes) implements TypedContentView { }
    public record VideoEpisodeView(
            String id, String title, int position, boolean preview, MediaSourceView source,
            MediaSourceView poster, List<VideoSubtitleView> subtitles
    ) { }
    public record VideoSubtitleView(
            String id, String languageTag, String label, SubtitleFormat format,
            boolean defaultSubtitle, int position, MediaSourceView source
    ) { }

    public record MusicContentView(
            String kind, String albumTitle, String albumArtist, LocalDate releaseDate, List<MusicTrackView> tracks
    ) implements TypedContentView { }
    public record MusicTrackView(
            String id, String title, String artist, int discNumber, int trackNumber, int position,
            MediaSourceView source, MediaSourceView cover, List<MusicLyricsView> lyrics
    ) { }
    public record MusicLyricsView(
            String id, String languageTag, LyricsFormat format, String contentText,
            MediaSourceView source, int offsetMs, boolean defaultLyrics
    ) { }

    public record LiteratureContentView(String kind, int wordCount, int readingMinutes) implements TypedContentView { }
    public record GalleryContentView(String kind, String layoutStyle, List<GalleryImageView> images) implements TypedContentView { }
    public record GalleryImageView(
            String id, int position, String title, String caption, String altText,
            MediaSourceView source, MediaSourceView thumbnail
    ) { }
    public record GameContentView(
            String kind, String developer, String engine, LocalDate releaseDate, List<GamePackageView> packages
    ) implements TypedContentView { }
    public record GamePackageView(
            String id, String platform, String architecture, String versionName,
            int position, MediaSourceView source
    ) { }
}
