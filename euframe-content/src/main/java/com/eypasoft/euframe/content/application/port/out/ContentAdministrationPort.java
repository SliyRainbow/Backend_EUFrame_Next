package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel;
import com.eypasoft.euframe.content.api.query.ContentAdministrationView;
import com.eypasoft.euframe.content.api.model.ArticleRevisionStatus;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ArticleVisibility;
import com.eypasoft.euframe.content.api.model.ContentDownloadSettings;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.api.model.DownloadPolicy;
import com.eypasoft.euframe.content.domain.model.GalleryLayout;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public interface ContentAdministrationPort {
    PageResult<ContentAdministrationView.Item> find(ArticleStatus status, String titleKeyword, PageWindow pageable);

    default PageResult<ContentAdministrationView.Item> find(
            ArticleType type, ArticleStatus status, String titleKeyword, PageWindow pageable
    ) {
        return find(status, titleKeyword, pageable);
    }

    /** 待审队列：待审的作品与待审的修订稿，按进入队列的时间先来先审 */
    PageResult<ContentAdministrationView.QueueItem> findReviewQueue(PageWindow pageable);

    default PageResult<ContentAdministrationView.QueueItem> findReviewQueue(
            ArticleType type,
            ContentAdministrationView.ReviewSubject subject,
            PageWindow pageable
    ) {
        return findReviewQueue(pageable);
    }

    long countReviewQueue();

    default ContentAdministrationView.DashboardCounts dashboardCounts() {
        return new ContentAdministrationView.DashboardCounts(
                countAll(),
                countReviewQueue(),
                countByStatus(ArticleStatus.PUBLISHED),
                countByStatus(ArticleStatus.REJECTED),
                countByStatus(ArticleStatus.DRAFT),
                countByStatus(ArticleStatus.ARCHIVED)
        );
    }

    /** 审核台要的作品信息：作者与投稿统计、作品当前引用的媒体、审核记录。作品内容另由详情组装 */
    Optional<ReviewRecord> findReviewRecord(long articleId);

    Optional<ReviewTarget> findReviewTarget(long articleId);

    boolean hasPublishableMedia(long articleId, ArticleType type);

    /** 审核送审的作品本身：通过即发布（小说的章节随之记下首次发布时间），驳回退回作者 */
    int updateReview(long articleId, ArticleStatus status, String reason, long reviewerId, long expectedVersion);

    /** 下架退回：已发布 → 已驳回，原因写给作者 */
    int takeDown(long articleId, String reason, long reviewerId, long expectedVersion);

    /** 删除作品（软删除，任何状态） */
    int softDelete(long articleId, long expectedVersion);

    /** 封面与正文插图共用：属于作者或当前审核员、已就绪的图片。 */
    boolean isUsableReviewImage(long articleId, long assetId, long reviewerId);

    /** 下载权限目标校验：作品当前已引用的资产，或作者/当前审核员名下已就绪的资产。 */
    boolean isUsableReviewDownloadAsset(long articleId, long assetId, long reviewerId);

    /** 查询作品当前已登记引用的全部媒体资产 ID（主媒体注册表 + 下载登记表），供结构化修订作为保留资产白名单。 */
    default Set<Long> findReferencedAssetIds(long articleId) {
        return Set.of();
    }

    boolean isCompatibleReviewReplacement(long articleId, long oldAssetId, long newAssetId, long reviewerId);

    /** 待审修订稿内新上传媒体的同类型替换校验：新资产需属于作者或当前审核员、已就绪且与旧资产媒体大类一致。 */
    default boolean isCompatibleRevisionAssetReplacement(long articleId, long oldAssetId, long newAssetId, long reviewerId) {
        return isCompatibleReviewReplacement(articleId, oldAssetId, newAssetId, reviewerId);
    }

    int updateReviewRevision(long articleId, String title, String summary, String sanitizedBodyHtml,
                             Long coverAssetId, ContentRating rating, long expectedVersion);

    void updateReviewVisibility(long articleId, ArticleVisibility visibility);

    void replaceReviewTags(long articleId, List<String> tags);

    void replaceReviewTaxonomy(long articleId, ArticleType type,
                               List<ContentArticleWriteModel.TaxonomyAssignment> taxonomy);

    /** 按修订后的正文重建插图登记（BODY_IMAGE）；assetIds 已逐个校验过。 */
    void replaceBodyImages(long articleId, List<Long> assetIds);

    void replaceReviewAsset(long articleId, long oldAssetId, long newAssetId);

    /** 审核员结构化修订视频分集、分集海报与多语字幕。 */
    default void replaceReviewVideoContent(long articleId, ContentArticleWriteModel.VideoWriteModel video) {
        throw new UnsupportedOperationException("replaceReviewVideoContent is not implemented");
    }

    /** 审核员结构化修订音乐曲目、单曲封面与 LRC/纯文本歌词。 */
    default void replaceReviewMusicTracks(long articleId, List<ContentArticleWriteModel.MusicTrackWriteModel> tracks) {
        throw new UnsupportedOperationException("replaceReviewMusicTracks is not implemented");
    }

    /** 审核员结构化修订图集图片序列及标题说明。 */
    default void replaceReviewGalleryImages(long articleId, List<ContentArticleWriteModel.GalleryImageWriteModel> images) {
        throw new UnsupportedOperationException("replaceReviewGalleryImages is not implemented");
    }

    /** 审核员结构化修订游戏发行版本、安装包及网盘链接。 */
    default void replaceReviewGameReleases(long articleId, List<ContentArticleWriteModel.GameReleaseWriteModel> releases) {
        throw new UnsupportedOperationException("replaceReviewGameReleases is not implemented");
    }

    /** 审核员结构化修订游戏实机展示媒体（PROMOTION）。 */
    default void replaceReviewGameMedia(long articleId, List<ContentArticleWriteModel.GameMediaWriteModel> media) {
        throw new UnsupportedOperationException("replaceReviewGameMedia is not implemented");
    }

    /** 审核员按章修订小说章节标题与正文，并同步更新章节插图及全书字数与预计阅读时长。 */
    void updateReviewLiteratureChapters(long articleId, List<RevisedChapter> chapters);

    /** 审核员移除小说中的违规章节（至少保留一章），自动重排剩余章节序号并重算全书字数与阅读时长。 */
    default void removeReviewLiteratureChapters(long articleId, Set<Long> chapterIds) {
        throw new UnsupportedOperationException("removeReviewLiteratureChapters is not implemented");
    }

    /** 审核员修订游戏作品的开发团队、游戏引擎与首发日期。 */
    void updateReviewGameMetadata(long articleId, String developer, String engine, LocalDate releaseDate);

    /** 审核员修订音乐作品的专辑名称、专辑艺人与发行日期。 */
    void updateReviewMusicMetadata(long articleId, String albumTitle, String albumArtist, LocalDate releaseDate);

    /** 审核员修订图集作品的展示布局方式。 */
    void updateReviewGalleryLayout(long articleId, GalleryLayout layoutStyle);

    /** 审核员修订站内下载文件权限（含新增独立下载附件）与小说电子书导出权限。 */
    void updateReviewDownloads(long articleId, ContentDownloadSettings downloads);

    /** 审核员修订游戏外部网盘链接的下载门槛。 */
    void updateReviewGameLinkPolicies(long articleId, List<GameLinkPolicy> policies);

    /** @param revision 这次操作针对修订稿（修订稿的通过、驳回），前后状态记作品本身的 */
    void appendReviewEvent(long articleId, long reviewerId, String action, ArticleStatus fromStatus,
                           ArticleStatus toStatus, String reasonCode, String reason, String internalNote, boolean revision);

    long countAll();

    long countByStatus(ArticleStatus status);

    /** @param revisionStatus 作品修订稿的状态，没有修订稿时为 null */
    record ReviewTarget(long id, long authorId, ArticleType type, ArticleStatus status, long version, String title,
                        ArticleRevisionStatus revisionStatus) { }

    record RevisedChapter(long chapterId, String title, String sanitizedBodyHtml,
                          String plainText, int wordCount, List<Long> imageAssetIds) { }

    record GameLinkPolicy(long linkId, DownloadPolicy downloadPolicy) { }

    record ReviewRecord(
            long id, ArticleType type, ArticleStatus status, long version, Instant createdAt, Instant updatedAt,
            Instant publishedAt, String rejectionReason, ContentAdministrationView.ReviewAuthor author,
            List<ContentAdministrationView.MediaItem> media, List<ContentAdministrationView.ReviewEvent> history
    ) { }
}
