package com.eypasoft.euframe.content.api;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.content.api.query.ContentAdministrationView;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ArticleVisibility;
import com.eypasoft.euframe.content.api.model.ContentDownloadSettings;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.api.model.DownloadPolicy;
import com.eypasoft.euframe.content.api.model.GameArchitecture;
import com.eypasoft.euframe.content.api.model.GamePlatform;
import com.eypasoft.euframe.content.api.model.LyricsFormat;
import com.eypasoft.euframe.content.api.model.SubtitleFormat;

import java.time.LocalDate;
import java.util.List;

/**
 * 编辑、管理员对站上作品的处置。每个操作都带上审核员看到的作品版本，作者或别的审核员先改过就报冲突。
 * 审核结论、下架、删除都会以站内通知告诉作者（附审核员写的原因）。
 */
public interface ManageContentUseCase {
    /** @param keyword 标题模糊搜索；null/空白表示不筛选。 */
    PageResult<ContentAdministrationView.Item> list(ArticleStatus status, String keyword, int page, int size);

    default PageResult<ContentAdministrationView.Item> list(
            ArticleType type, ArticleStatus status, String keyword, int page, int size
    ) {
        return list(status, keyword, page, size);
    }

    /**
     * 审核现在待审的内容：送审的作品本身，或已发布作品的修订稿（由作品当前的情况决定，不用调用方指明）。
     * 修订稿通过即替换线上内容；驳回修订稿时线上版本不变。
     */
    void review(long articleId, ReviewDecision decision, String reasonCode, String reason,
                String internalNote, long expectedVersion, long reviewerId);

    /** 下架退回：已发布的作品撤下线，退回作者修改，作者改好后重新送审；原因必填 */
    void takeDown(long articleId, String reasonCode, String reason, String internalNote,
                  long expectedVersion, long reviewerId);

    /** 删除作品（任何状态），不可恢复；原因必填，会告诉作者 */
    void delete(long articleId, String reasonCode, String reason, String internalNote,
                long expectedVersion, long reviewerId);

    long revise(long articleId, ReviewRevision revision, long reviewerId);

    ContentAdministrationView.DashboardCounts dashboardCounts();

    /** 待审核总数（含待审新稿与待审修订稿），仅做索引计数，供管理端侧栏角标使用。 */
    long countPendingReviews();

    enum ReviewDecision { APPROVE, REJECT }

    /**
     * 审核员原位修订命令：
     * - 基础字段（标题、简介、正文、封面、分级、可见性、标签、子分类）全品类共享；
     * - 各品类结构化资源（视频分集与字幕、音乐曲目与歌词、图集图片、游戏发行版本/包体/网盘与宣传媒体、小说章节）按非 null 增量提交；
     * - 站内下载权限与额外独立下载附件统一收口至 {@code downloads}（{@code content.article_download} 单一真源）。
     */
    record ReviewRevision(
            String title,
            String summary,
            String bodyHtml,
            Long coverAssetId,
            ContentRating rating,
            ArticleVisibility visibility,
            List<String> tags,
            List<Long> taxonomyTermIds,
            List<ChapterRevision> chapters,
            List<Long> removedChapterIds,
            List<Integer> removedChapterPositions,
            List<VideoEpisodeRevision> videoEpisodes,
            List<MusicTrackRevision> musicTracks,
            List<GalleryImageRevision> galleryImages,
            List<GameReleaseRevision> gameReleases,
            List<GameMediaRevision> gameMedia,
            GameMetadataRevision gameMetadata,
            MusicMetadataRevision musicMetadata,
            String galleryLayout,
            ContentDownloadSettings downloads,
            String internalNote,
            long expectedVersion
    ) {
        public ReviewRevision {
            chapters = chapters == null ? List.of() : List.copyOf(chapters);
            removedChapterIds = removedChapterIds == null ? List.of() : List.copyOf(removedChapterIds);
            removedChapterPositions = removedChapterPositions == null ? List.of() : List.copyOf(removedChapterPositions);
            videoEpisodes = videoEpisodes == null ? null : List.copyOf(videoEpisodes);
            musicTracks = musicTracks == null ? null : List.copyOf(musicTracks);
            galleryImages = galleryImages == null ? null : List.copyOf(galleryImages);
            gameReleases = gameReleases == null ? null : List.copyOf(gameReleases);
            gameMedia = gameMedia == null ? null : List.copyOf(gameMedia);
        }

        public ReviewRevision(
                String title,
                String summary,
                String bodyHtml,
                Long coverAssetId,
                ContentRating rating,
                List<String> tags,
                List<ChapterRevision> chapters,
                GameMetadataRevision gameMetadata,
                String internalNote,
                long expectedVersion
        ) {
            this(title, summary, bodyHtml, coverAssetId, rating, null, tags, null,
                    chapters, List.of(), List.of(), null, null, null, null, null,
                    gameMetadata, null, null, null, internalNote, expectedVersion);
        }

        public ReviewRevision(
                String title,
                String summary,
                String bodyHtml,
                Long coverAssetId,
                List<String> tags,
                List<ChapterRevision> chapters,
                GameMetadataRevision gameMetadata,
                String internalNote,
                long expectedVersion
        ) {
            this(title, summary, bodyHtml, coverAssetId, null, tags, chapters, gameMetadata, internalNote, expectedVersion);
        }

        public ReviewRevision(
                String title,
                String summary,
                String bodyHtml,
                Long coverAssetId,
                List<String> tags,
                String internalNote,
                long expectedVersion
        ) {
            this(title, summary, bodyHtml, coverAssetId, null, tags, List.of(), null, internalNote, expectedVersion);
        }
    }

    record ChapterRevision(Long chapterId, Integer position, String title, String bodyHtml) {
        public ChapterRevision(long chapterId, String title, String bodyHtml) {
            this(chapterId, null, title, bodyHtml);
        }
    }

    record VideoEpisodeRevision(
            Long episodeId,
            String title,
            int position,
            long videoAssetId,
            Long posterAssetId,
            List<VideoSubtitleRevision> subtitles
    ) {
        public VideoEpisodeRevision {
            subtitles = subtitles == null ? List.of() : List.copyOf(subtitles);
        }
    }

    record VideoSubtitleRevision(
            Long subtitleId,
            long assetId,
            String languageTag,
            String label,
            SubtitleFormat format,
            boolean defaultSubtitle,
            int position
    ) { }

    record MusicTrackRevision(
            Long trackId,
            String title,
            String artist,
            int discNumber,
            int trackNumber,
            int position,
            long audioAssetId,
            Long coverAssetId,
            List<MusicLyricsRevision> lyrics
    ) {
        public MusicTrackRevision {
            lyrics = lyrics == null ? List.of() : List.copyOf(lyrics);
        }
    }

    record MusicLyricsRevision(
            Long lyricsId,
            String languageTag,
            LyricsFormat format,
            String contentText,
            Long sourceAssetId,
            int offsetMs,
            boolean defaultLyrics
    ) { }

    record GalleryImageRevision(
            Long imageId,
            long imageAssetId,
            int position,
            String title,
            String caption,
            String altText
    ) { }

    record GameMediaRevision(long assetId, int position, String label) { }

    record GameReleaseRevision(
            Long releaseId,
            String versionName,
            LocalDate releaseDate,
            String notes,
            int position,
            List<GamePackageRevision> packages,
            List<GameDownloadLinkRevision> links
    ) {
        public GameReleaseRevision {
            packages = packages == null ? List.of() : List.copyOf(packages);
            links = links == null ? List.of() : List.copyOf(links);
        }
    }

    record GamePackageRevision(
            Long packageId,
            long assetId,
            String label,
            GamePlatform platform,
            GameArchitecture architecture,
            int position
    ) { }

    record GameDownloadLinkRevision(
            Long linkId,
            String label,
            String url,
            String extractionCode,
            GamePlatform platform,
            int position,
            DownloadPolicy downloadPolicy
    ) { }

    record GameMetadataRevision(String developer, String engine, LocalDate releaseDate) { }

    record MusicMetadataRevision(String albumTitle, String albumArtist, LocalDate releaseDate) { }
}
