package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.domain.model.DownloadPolicy;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ArticleVisibility;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.content.domain.model.GameArchitecture;
import com.eypasoft.euframe.content.domain.model.GamePlatform;
import com.eypasoft.euframe.content.domain.model.LyricsFormat;
import com.eypasoft.euframe.content.domain.model.SubtitleFormat;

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
        TypedContentView content,
        DownloadsView downloads
) {
    public ContentArticleDetailView(String id, String authorId, ArticleType type, ArticleStatus status,
            ArticleVisibility visibility, String slug, String title, String summary, String bodyHtml,
            ContentRating rating, Instant publishedAt, Instant updatedAt, long version, List<String> tags,
            List<TaxonomyView> taxonomy, MediaSourceView cover, AuthorView author, StatisticsView stats, TypedContentView content) {
        this(id, authorId, type, status, visibility, slug, title, summary, bodyHtml, rating, publishedAt, updatedAt,
                version, tags, taxonomy, cover, author, stats, content, null);
    }

    public record DownloadsView(List<DownloadResourceView> resources,
            DownloadPolicy ebookPolicy, boolean ebookAllowed) { }
    public record DownloadResourceView(String assetId, String filename, String kind, long byteSize,
            DownloadPolicy policy, boolean allowed) { }

    public ContentArticleDetailView withDownloads(DownloadsView value) {
        return new ContentArticleDetailView(id, authorId, type, status, visibility, slug, title, summary, bodyHtml,
                rating, publishedAt, updatedAt, version, tags, taxonomy, cover, author, stats, content, value);
    }

    public ContentArticleDetailView withBodyHtml(String visibleBody) {
        return new ContentArticleDetailView(id, authorId, type, status, visibility, slug, title, summary, visibleBody,
                rating, publishedAt, updatedAt, version, tags, taxonomy, cover, author, stats, content, downloads);
    }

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
            String id, String title, int position, MediaSourceView source,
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

    /** @param chapters 目录，按顺序；正文走单独的章节接口 */
    public record LiteratureContentView(
            String kind, int wordCount, int readingMinutes, List<LiteratureChapterView> chapters
    ) implements TypedContentView { }

    /**
     * 目录里的一章。
     *
     * @param id          修订稿里新加、还没落到作品上的章节为 null
     * @param publishedAt 这一章首次对读者可见的时间；作品还没发布过、或是修订稿里新加的章节为 null
     * @param bodyHtml    只有修订稿里改过（或新加）的章节才带：那一版还不在章节表里，没法按章加载；其余一律为 null、不输出
     */
    public record LiteratureChapterView(
            String id, String title, int position, int wordCount, Instant publishedAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) String bodyHtml
    ) {
        public LiteratureChapterView(String id, String title, int position, int wordCount, Instant publishedAt) {
            this(id, title, position, wordCount, publishedAt, null);
        }
    }
    public record GalleryContentView(String kind, String layoutStyle, List<GalleryImageView> images) implements TypedContentView { }
    public record GalleryImageView(
            String id, int position, String title, String caption, String altText,
            MediaSourceView source, MediaSourceView thumbnail
    ) { }
    public record GameContentView(
            String kind, String developer, String engine, LocalDate releaseDate, List<GameReleaseView> releases,
            List<GameMediaView> media
    ) implements TypedContentView {
        public GameContentView(String kind, String developer, String engine, LocalDate releaseDate, List<GameReleaseView> releases) {
            this(kind, developer, engine, releaseDate, releases, List.of());
        }
        public GameContentView {
            media = media == null ? List.of() : List.copyOf(media);
        }
    }
    public record GameMediaView(int position, String label, MediaSourceView source) { }
    /** @param versionName 空串表示未标注版本 */
    public record GameReleaseView(
            String id, String versionName, LocalDate releaseDate, String notes, int position,
            List<GamePackageView> packages, List<GameDownloadLinkView> links
    ) { }
    /** @param fileName 作者上传时的文件名（下载时也用它作文件名）；媒体地址里未必带有原名 */
    public record GamePackageView(
            String id, String label, GamePlatform platform, GameArchitecture architecture,
            int position, String fileName, MediaSourceView source
    ) { }
    /**
     * 网盘链接。公开详情（会进缓存）里 {@code url}、{@code extractionCode} 恒为 null，只给出域名；
     * 读者要完整地址得走单独的发放接口（登录 + 下载限流）。作者编辑自己的作品时才带回原值。
     */
    public record GameDownloadLinkView(
            String id, String label, GamePlatform platform, String host, int position,
            String url, String extractionCode,
            DownloadPolicy downloadPolicy
    ) {
        public GameDownloadLinkView(String id, String label, GamePlatform platform, String host, int position, String url, String extractionCode) {
            this(id, label, platform, host, position, url, extractionCode, DownloadPolicy.ALLOW);
        }
        public GameDownloadLinkView {
            if (downloadPolicy == null) downloadPolicy = DownloadPolicy.ALLOW;
        }
 }
}
