package com.eypasoft.euframe.admin.service;

import com.eypasoft.euframe.admin.dto.AdminDTO;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.content.application.port.in.ContentReviewQuery;
import com.eypasoft.euframe.content.application.port.in.ManageContentUseCase;
import com.eypasoft.euframe.content.application.query.ContentAdministrationView;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import org.springframework.stereotype.Service;

import java.util.Optional;

@Service
public class AdminContentService {
    private final ManageContentUseCase content;
    private final ContentReviewQuery review;

    public AdminContentService(ManageContentUseCase content, ContentReviewQuery review) {
        this.content = content;
        this.review = review;
    }

    public PageResult<ContentAdministrationView.Item> getContentList(ArticleStatus status, String keyword, int page, int size) {
        return content.list(status, keyword, page, size);
    }

    public PageResult<ContentAdministrationView.QueueItem> getReviewQueue(int page, int size) {
        return review.queue(page, size);
    }

    public Optional<ContentAdministrationView.ReviewDetail> getReviewDetail(long articleId) {
        return review.detail(articleId);
    }

    public Optional<ContentAdministrationView.ReviewChapter> getReviewChapter(long articleId, long chapterId) {
        return review.chapter(articleId, chapterId);
    }

    public void review(long articleId, AdminDTO.ReviewRequest request, long reviewerId) {
        ManageContentUseCase.ReviewDecision decision = "approve".equalsIgnoreCase(request.getAction())
                ? ManageContentUseCase.ReviewDecision.APPROVE
                : ManageContentUseCase.ReviewDecision.REJECT;
        content.review(articleId, decision, request.getReasonCode(), request.getReason(),
                request.getNote(), request.getVersion(), reviewerId);
    }

    public void takeDown(long articleId, AdminDTO.ContentActionRequest request, long reviewerId) {
        content.takeDown(articleId, request.getReasonCode(), request.getReason(), request.getNote(),
                request.getVersion(), reviewerId);
    }

    public void delete(long articleId, AdminDTO.ContentActionRequest request, long reviewerId) {
        content.delete(articleId, request.getReasonCode(), request.getReason(), request.getNote(),
                request.getVersion(), reviewerId);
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
