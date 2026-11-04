package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.content.application.query.ContentAdministrationView;
import com.eypasoft.euframe.content.domain.model.ArticleRevisionStatus;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ContentAdministrationPort {
    PageResult<ContentAdministrationView.Item> find(ArticleStatus status, String titleKeyword, PageWindow pageable);

    /** 待审队列：待审的作品与待审的修订稿，按进入队列的时间先来先审 */
    PageResult<ContentAdministrationView.QueueItem> findReviewQueue(PageWindow pageable);

    long countReviewQueue();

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

    boolean isUsableReviewAsset(long articleId, long assetId, long reviewerId);

    boolean isCompatibleReviewReplacement(long articleId, long oldAssetId, long newAssetId, long reviewerId);

    int updateReviewRevision(long articleId, String title, String summary, String sanitizedBodyHtml,
                             Long coverAssetId, long expectedVersion);

    void replaceReviewTags(long articleId, List<String> tags);

    void replaceReviewAttachments(long articleId, List<ReviewAttachment> attachments);

    /** 按修订后的正文重建插图登记（BODY_IMAGE）；assetIds 已逐个校验过。 */
    void replaceBodyImages(long articleId, List<Long> assetIds);

    void replaceReviewAsset(long articleId, long oldAssetId, long newAssetId);

    /** @param revision 这次操作针对修订稿（修订稿的通过、驳回），前后状态记作品本身的 */
    void appendReviewEvent(long articleId, long reviewerId, String action, ArticleStatus fromStatus,
                           ArticleStatus toStatus, String reasonCode, String reason, String internalNote, boolean revision);

    long countAll();

    long countByStatus(ArticleStatus status);

    /** @param revisionStatus 作品修订稿的状态，没有修订稿时为 null */
    record ReviewTarget(long id, long authorId, ArticleType type, ArticleStatus status, long version, String title,
                        ArticleRevisionStatus revisionStatus) { }

    record ReviewAttachment(long assetId, String role, String caption) { }

    record ReviewRecord(
            long id, ArticleType type, ArticleStatus status, long version, Instant createdAt, Instant updatedAt,
            Instant publishedAt, String rejectionReason, ContentAdministrationView.ReviewAuthor author,
            List<ContentAdministrationView.MediaItem> media, List<ContentAdministrationView.ReviewEvent> history
    ) { }
}
