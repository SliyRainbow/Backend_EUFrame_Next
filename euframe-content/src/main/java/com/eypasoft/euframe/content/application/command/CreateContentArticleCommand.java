package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.content.domain.model.ContentDownloadSettings;
import com.eypasoft.euframe.content.domain.model.DownloadPolicy;

import java.time.LocalDate;
import java.util.List;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ArticleVisibility;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.content.domain.model.GalleryLayout;
import com.eypasoft.euframe.content.domain.model.GameArchitecture;
import com.eypasoft.euframe.content.domain.model.GamePlatform;
import com.eypasoft.euframe.content.domain.model.LyricsFormat;
import com.eypasoft.euframe.content.domain.model.SubtitleFormat;

public record CreateContentArticleCommand(
        ArticleType type,
        ArticleStatus status,
        ArticleVisibility visibility,
        String title,
        String summary,
        String bodyHtml,
        Long coverAssetId,
        ContentRating rating,
        List<String> tags,
        List<Long> taxonomyTermIds,
        TypedContentCommand content,
        ContentDownloadSettings downloads
) {
    public CreateContentArticleCommand(ArticleType type, ArticleStatus status, ArticleVisibility visibility, String title,
            String summary, String bodyHtml, Long coverAssetId, ContentRating rating, List<String> tags,
            List<Long> taxonomyTermIds, TypedContentCommand content) {
        this(type, status, visibility, title, summary, bodyHtml, coverAssetId, rating, tags, taxonomyTermIds, content, null);
    }

    public CreateContentArticleCommand {
        tags = tags == null ? List.of() : List.copyOf(tags);
        taxonomyTermIds = taxonomyTermIds == null ? List.of() : List.copyOf(taxonomyTermIds);
    }

    public sealed interface TypedContentCommand permits VideoCommand, MusicCommand, GalleryCommand, GameCommand, LiteratureCommand {
        ArticleType type();
    }

    public record VideoCommand(List<VideoEpisodeCommand> episodes) implements TypedContentCommand {
        public VideoCommand {
            episodes = episodes == null ? List.of() : List.copyOf(episodes);
        }

        @Override
        public ArticleType type() {
            return ArticleType.VIDEO;
        }
    }

    public record VideoEpisodeCommand(
            Long episodeId,
            String title,
            int position,
            long videoAssetId,
            Long posterAssetId,
            List<VideoSubtitleCommand> subtitles
    ) {
        public VideoEpisodeCommand {
            subtitles = subtitles == null ? List.of() : List.copyOf(subtitles);
        }

        public VideoEpisodeCommand(
                String title, int position, long videoAssetId, Long posterAssetId,
                List<VideoSubtitleCommand> subtitles
        ) {
            this(null, title, position, videoAssetId, posterAssetId, subtitles);
        }
    }

    public record VideoSubtitleCommand(
            Long subtitleId,
            long assetId,
            String languageTag,
            String label,
            SubtitleFormat format,
            boolean defaultSubtitle,
            int position
    ) {
        public VideoSubtitleCommand(long assetId, String languageTag, String label, SubtitleFormat format,
                                    boolean defaultSubtitle, int position) {
            this(null, assetId, languageTag, label, format, defaultSubtitle, position);
        }
    }

    public record MusicCommand(
            String albumTitle,
            String albumArtist,
            LocalDate releaseDate,
            List<MusicTrackCommand> tracks
    ) implements TypedContentCommand {
        public MusicCommand {
            tracks = tracks == null ? List.of() : List.copyOf(tracks);
        }

        @Override
        public ArticleType type() {
            return ArticleType.MUSIC;
        }
    }

    public record MusicTrackCommand(
            Long trackId,
            String title,
            String artist,
            int discNumber,
            int trackNumber,
            int position,
            long audioAssetId,
            Long coverAssetId,
            List<MusicLyricsCommand> lyrics
    ) {
        public MusicTrackCommand {
            lyrics = lyrics == null ? List.of() : List.copyOf(lyrics);
        }

        public MusicTrackCommand(
                String title, String artist, int discNumber, int trackNumber, int position,
                long audioAssetId, Long coverAssetId, List<MusicLyricsCommand> lyrics
        ) {
            this(null, title, artist, discNumber, trackNumber, position, audioAssetId, coverAssetId, lyrics);
        }
    }

    public record MusicLyricsCommand(
            Long lyricsId,
            String languageTag,
            LyricsFormat format,
            String contentText,
            Long sourceAssetId,
            int offsetMs,
            boolean defaultLyrics
    ) {
        public MusicLyricsCommand(String languageTag, LyricsFormat format, String contentText, Long sourceAssetId,
                                  int offsetMs, boolean defaultLyrics) {
            this(null, languageTag, format, contentText, sourceAssetId, offsetMs, defaultLyrics);
        }
    }

    /** @param layout 为空时按瀑布流 */
    public record GalleryCommand(GalleryLayout layout, List<GalleryImageCommand> images) implements TypedContentCommand {
        public GalleryCommand {
            images = images == null ? List.of() : List.copyOf(images);
        }

        @Override
        public ArticleType type() {
            return ArticleType.GALLERY;
        }
    }

    public record GalleryImageCommand(
            Long imageId,
            long imageAssetId,
            int position,
            String title,
            String caption,
            String altText
    ) { }

    /**
     * 小说：作品正文是作品介绍，章节按目录顺序排列，随作品一起保存、提交、审核。
     */
    public record LiteratureCommand(List<LiteratureChapterCommand> chapters) implements TypedContentCommand {
        public LiteratureCommand {
            chapters = chapters == null ? List.of() : List.copyOf(chapters);
        }

        @Override
        public ArticleType type() {
            return ArticleType.LITERATURE;
        }
    }

    /**
     * @param chapterId 已有章节的 id，新章节为空
     * @param bodyHtml  章节正文；为空表示沿用这一章现在的正文（只对已有章节有效）——
     *                  编辑器按需加载正文，作者没打开过的章节不回传，长篇保存时不必整部重传
     */
    public record LiteratureChapterCommand(Long chapterId, String title, String bodyHtml) { }

    /**
     * @param releaseDate 游戏的首发日期；各版本另有自己的发行日期
     * @param media       宣传视频与实机截图；为 {@code null} 表示未提交该字段（如旧版修订稿），落库时保留现有宣传素材
     */
    public record GameCommand(
            String developer,
            String engine,
            LocalDate releaseDate,
            List<GameReleaseCommand> releases,
            List<GameMediaCommand> media
    ) implements TypedContentCommand {
        public GameCommand(
                String developer,
                String engine,
                LocalDate releaseDate,
                List<GameReleaseCommand> releases
        ) {
            this(developer, engine, releaseDate, releases, null);
        }

        public GameCommand {
            releases = releases == null ? List.of() : List.copyOf(releases);
            media = media == null ? null : List.copyOf(media);
        }

        @Override
        public ArticleType type() {
            return ArticleType.GAME;
        }
    }

    /**
     * 游戏详情首屏轮播展示的宣传视频或实机截图，持久化至 {@code content.article_asset (asset_role = 'PROMOTION')}。
     */
    public record GameMediaCommand(
            long assetId,
            int position,
            String label
    ) { }

    /** @param versionName 为空表示未标注版本 */
    public record GameReleaseCommand(
            Long releaseId,
            String versionName,
            LocalDate releaseDate,
            String notes,
            int position,
            List<GamePackageCommand> packages,
            List<GameDownloadLinkCommand> links
    ) {
        public GameReleaseCommand {
            packages = packages == null ? List.of() : List.copyOf(packages);
            links = links == null ? List.of() : List.copyOf(links);
        }
    }

    public record GamePackageCommand(
            Long packageId,
            long assetId,
            String label,
            GamePlatform platform,
            GameArchitecture architecture,
            int position
    ) { }

    public record GameDownloadLinkCommand(
            Long linkId,
            String label,
            String url,
            String extractionCode,
            GamePlatform platform,
            int position,
            DownloadPolicy downloadPolicy
    ) {
        public GameDownloadLinkCommand(Long linkId, String label, String url, String extractionCode, GamePlatform platform, int position) {
            this(linkId, label, url, extractionCode, platform, position, DownloadPolicy.ALLOW);
        }
        public GameDownloadLinkCommand {
            if (downloadPolicy == null) downloadPolicy = DownloadPolicy.ALLOW;
        }
 }
}
