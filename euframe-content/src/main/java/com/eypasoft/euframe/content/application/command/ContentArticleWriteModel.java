package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.content.domain.model.ContentDownloadSettings;
import com.eypasoft.euframe.content.domain.model.DownloadPolicy;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ArticleVisibility;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.content.domain.model.GalleryLayout;
import com.eypasoft.euframe.content.domain.model.GameArchitecture;
import com.eypasoft.euframe.content.domain.model.GamePlatform;
import com.eypasoft.euframe.content.domain.model.LiteratureWordCount;
import com.eypasoft.euframe.content.domain.model.LyricsFormat;
import com.eypasoft.euframe.content.domain.model.SubtitleFormat;

/**
 * 一次作者写入（创建或编辑）校验完成后的完整作品，交给持久化端口原样落库。
 *
 * @param bodyImageAssetIds 正文里嵌入的本站插图（已校验属于作者），落库时登记为作品的 BODY_IMAGE 附件，读者才能访问
 */
public record ContentArticleWriteModel(
        ArticleType type,
        ArticleStatus status,
        ArticleVisibility visibility,
        String title,
        String summary,
        String sanitizedBodyHtml,
        List<Long> bodyImageAssetIds,
        Long coverAssetId,
        ContentRating rating,
        Instant publishedAt,
        List<String> tags,
        List<TaxonomyAssignment> taxonomy,
        TypedContentWriteModel content,
        ContentDownloadSettings downloads
) {
    public ContentArticleWriteModel(ArticleType type, ArticleStatus status, ArticleVisibility visibility, String title,
            String summary, String sanitizedBodyHtml, List<Long> bodyImageAssetIds, Long coverAssetId, ContentRating rating,
            Instant publishedAt, List<String> tags, List<TaxonomyAssignment> taxonomy, TypedContentWriteModel content) {
        this(type, status, visibility, title, summary, sanitizedBodyHtml, bodyImageAssetIds, coverAssetId,
                rating, publishedAt, tags, taxonomy, content, null);
    }

    public ContentArticleWriteModel {
        bodyImageAssetIds = bodyImageAssetIds == null ? List.of() : List.copyOf(bodyImageAssetIds);
        taxonomy = taxonomy == null ? List.of() : List.copyOf(taxonomy);
    }

    /** 一条文章↔子分类关联；dimensionId 由服务层从 termId 解析确定，供 article_taxonomy 的复合外键使用。 */
    public record TaxonomyAssignment(long dimensionId, long termId, int position) { }

    public sealed interface TypedContentWriteModel permits VideoWriteModel, MusicWriteModel, GalleryWriteModel, GameWriteModel, LiteratureWriteModel { }

    public record VideoWriteModel(List<VideoEpisodeWriteModel> episodes) implements TypedContentWriteModel { }
    public record VideoEpisodeWriteModel(
            Long episodeId, String title, int position, long videoAssetId, Long posterAssetId, Long durationMs,
            List<VideoSubtitleWriteModel> subtitles
    ) {
        public VideoEpisodeWriteModel(
                String title, int position, long videoAssetId, Long posterAssetId, Long durationMs,
                List<VideoSubtitleWriteModel> subtitles
        ) {
            this(null, title, position, videoAssetId, posterAssetId, durationMs, subtitles);
        }
    }
    public record VideoSubtitleWriteModel(
            Long subtitleId, long assetId, String languageTag, String label, SubtitleFormat format,
            boolean defaultSubtitle, int position
    ) {
        public VideoSubtitleWriteModel(long assetId, String languageTag, String label, SubtitleFormat format,
                                       boolean defaultSubtitle, int position) {
            this(null, assetId, languageTag, label, format, defaultSubtitle, position);
        }
    }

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
            Long lyricsId, String languageTag, LyricsFormat format, String contentText, Long sourceAssetId,
            int offsetMs, boolean defaultLyrics
    ) {
        public MusicLyricsWriteModel(String languageTag, LyricsFormat format, String contentText, Long sourceAssetId,
                                     int offsetMs, boolean defaultLyrics) {
            this(null, languageTag, format, contentText, sourceAssetId, offsetMs, defaultLyrics);
        }
    }

    public record GalleryWriteModel(GalleryLayout layout, List<GalleryImageWriteModel> images) implements TypedContentWriteModel { }
    public record GalleryImageWriteModel(
            Long imageId, long imageAssetId, int position, String title, String caption, String altText
    ) { }

    /** 小说的章节，按目录顺序；作品的字数与阅读时长由持久化端口按章节汇总 */
    public record LiteratureWriteModel(List<LiteratureChapterWriteModel> chapters) implements TypedContentWriteModel {
        public LiteratureWriteModel {
            chapters = List.copyOf(chapters);
        }
    }

    /** @param text 为空表示沿用这一章现在的正文（只会出现在已有章节上） */
    public record LiteratureChapterWriteModel(Long chapterId, String title, int position, ChapterText text) { }

    /**
     * 校验、净化完成的章节正文。
     *
     * @param plainText     正文纯文本，持久化时与标题拼成检索文本
     * @param wordCount     正文字数（{@link LiteratureWordCount} 口径）
     * @param imageAssetIds 正文里的本站插图（已校验属于作者），按首次出现的顺序去重
     */
    public record ChapterText(String sanitizedBodyHtml, String plainText, int wordCount, List<Long> imageAssetIds) {
        public ChapterText {
            Objects.requireNonNull(sanitizedBodyHtml, "sanitizedBodyHtml");
            Objects.requireNonNull(plainText, "plainText");
            if (wordCount < 0) throw new IllegalArgumentException("chapter word count must not be negative");
            imageAssetIds = List.copyOf(imageAssetIds);
        }
    }

    public record GameWriteModel(
            String developer, String engine, LocalDate releaseDate, List<GameReleaseWriteModel> releases,
            List<GameMediaWriteModel> media
    ) implements TypedContentWriteModel {
        public GameWriteModel(
                String developer, String engine, LocalDate releaseDate, List<GameReleaseWriteModel> releases
        ) {
            this(developer, engine, releaseDate, releases, null);
        }

        public GameWriteModel {
            releases = List.copyOf(Objects.requireNonNull(releases, "releases"));
            media = media == null ? null : List.copyOf(media);
        }
    }
    public record GameMediaWriteModel(long assetId, int position, String label) { }
    public record GameReleaseWriteModel(
            Long releaseId, String versionName, LocalDate releaseDate, String notes, int position,
            List<GamePackageWriteModel> packages, List<GameDownloadLinkWriteModel> links
    ) { }
    public record GamePackageWriteModel(
            Long packageId, long assetId, String label, GamePlatform platform, GameArchitecture architecture, int position
    ) { }
    public record GameDownloadLinkWriteModel(
            Long linkId, String label, String url, String extractionCode, GamePlatform platform, int position,
            DownloadPolicy downloadPolicy
    ) {
        public GameDownloadLinkWriteModel(Long linkId, String label, String url, String extractionCode, GamePlatform platform, int position) {
            this(linkId, label, url, extractionCode, platform, position, DownloadPolicy.ALLOW);
        }
        public GameDownloadLinkWriteModel {
            if (downloadPolicy == null) downloadPolicy = DownloadPolicy.ALLOW;
        }
 }
}
