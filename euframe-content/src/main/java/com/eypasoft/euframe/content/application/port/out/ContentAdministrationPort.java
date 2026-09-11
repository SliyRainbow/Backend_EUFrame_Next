package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.application.query.ContentAdministrationView;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.Optional;
import java.util.List;

public interface ContentAdministrationPort {
    Page<ContentAdministrationView.Item> find(ArticleStatus status, String titleKeyword, Pageable pageable);

    Optional<ContentAdministrationView.ReviewDetail> findReviewDetail(long articleId);

    Optional<ReviewTarget> findReviewTarget(long articleId);

    boolean hasPublishableMedia(long articleId, ArticleType type);

    int updateReview(long articleId, ArticleStatus status, String reason, long reviewerId, long expectedVersion);

    boolean isUsableReviewCover(long articleId, long assetId, long reviewerId);

    boolean isUsableReviewAsset(long articleId, long assetId, long reviewerId);

    boolean isCompatibleReviewReplacement(long articleId, long oldAssetId, long newAssetId, long reviewerId);

    int updateReviewRevision(long articleId, String title, String summary, String sanitizedBodyHtml,
                             Long coverAssetId, long expectedVersion);

    void replaceReviewTags(long articleId, List<String> tags);

    void replaceReviewAttachments(long articleId, List<ReviewAttachment> attachments);

    void replaceReviewAsset(long articleId, long oldAssetId, long newAssetId);

    void appendReviewEvent(long articleId, long reviewerId, String action, ArticleStatus fromStatus,
                           ArticleStatus toStatus, String reasonCode, String reason, String internalNote);

    long countAll();

    long countByStatus(ArticleStatus status);

    record ReviewTarget(long id, ArticleType type, ArticleStatus status, long version) { }
    record ReviewAttachment(long assetId, String role, String caption) { }
}
