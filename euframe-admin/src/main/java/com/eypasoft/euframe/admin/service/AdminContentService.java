package com.eypasoft.euframe.admin.service;

import com.eypasoft.euframe.admin.dto.AdminDTO;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.content.application.port.in.ManageContentUseCase;
import com.eypasoft.euframe.content.application.query.ContentAdministrationView;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.Optional;

@Service
public class AdminContentService {
    private final ManageContentUseCase content;

    public AdminContentService(ManageContentUseCase content) {
        this.content = content;
    }

    @Transactional(readOnly = true)
    public PageResult<ContentAdministrationView.Item> getContentList(ArticleStatus status, String keyword, int page, int size) {
        return content.list(status, keyword, page, size);
    }

    @Transactional(readOnly = true)
    public PageResult<ContentAdministrationView.Item> getPendingContent(int page, int size) {
        return content.list(ArticleStatus.IN_REVIEW, null, page, size);
    }

    @Transactional(readOnly = true)
    public Optional<ContentAdministrationView.ReviewDetail> getReviewDetail(long articleId) {
        return content.reviewDetail(articleId);
    }

    public void review(long articleId, AdminDTO.ReviewRequest request, long reviewerId) {
        ManageContentUseCase.ReviewDecision decision = "approve".equalsIgnoreCase(request.getAction())
                ? ManageContentUseCase.ReviewDecision.APPROVE
                : ManageContentUseCase.ReviewDecision.REJECT;
        content.review(articleId, decision, request.getReasonCode(), request.getReason(),
                request.getNote(), request.getVersion(), reviewerId);
    }

    public long revise(long articleId, AdminDTO.ReviewRevisionRequest request, long reviewerId) {
        return content.revise(articleId, new ManageContentUseCase.ReviewRevision(
                request.getTitle(), request.getSummary(), request.getBodyHtml(), request.getCoverAssetId(),
                request.getTags(), request.getAttachments().stream().map(item ->
                        new ManageContentUseCase.ReviewAttachment(item.getAssetId(), item.getRole(), item.getCaption())).toList(),
                request.getMediaReplacements().stream().map(item ->
                        new ManageContentUseCase.MediaReplacement(item.getOldAssetId(), item.getNewAssetId())).toList(),
                request.getNote(), request.getVersion()), reviewerId);
    }
}
