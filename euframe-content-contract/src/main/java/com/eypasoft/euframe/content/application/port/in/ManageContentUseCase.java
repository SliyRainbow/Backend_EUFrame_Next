package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.content.application.query.ContentAdministrationView;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import java.util.List;
import java.util.Optional;

public interface ManageContentUseCase {
    /** @param keyword 标题模糊搜索；null/空白表示不筛选。 */
    PageResult<ContentAdministrationView.Item> list(ArticleStatus status, String keyword, int page, int size);
    Optional<ContentAdministrationView.ReviewDetail> reviewDetail(long articleId);
    void review(long articleId, ReviewDecision decision, String reasonCode, String reason,
                String internalNote, long expectedVersion, long reviewerId);
    long revise(long articleId, ReviewRevision revision, long reviewerId);
    ContentAdministrationView.DashboardCounts dashboardCounts();
    enum ReviewDecision { APPROVE, REJECT }
    record ReviewRevision(String title, String summary, String bodyHtml, Long coverAssetId,
                          List<String> tags, List<ReviewAttachment> attachments,
                          List<MediaReplacement> mediaReplacements, String internalNote,
                          long expectedVersion) { }
    record ReviewAttachment(long assetId, String role, String caption) { }
    record MediaReplacement(long oldAssetId, long newAssetId) { }
}
