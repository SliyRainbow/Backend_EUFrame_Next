package com.eypasoft.euframe.admin.service;

import com.eypasoft.euframe.admin.dto.AdminDTO;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.content.application.port.in.ContentReviewQuery;
import com.eypasoft.euframe.content.application.port.in.ManageContentUseCase;
import com.eypasoft.euframe.content.application.query.ContentAdministrationView;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ContentDownloadSettings;
import org.springframework.stereotype.Service;

import java.util.List;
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

    public PageResult<ContentAdministrationView.Item> getContentList(
            ArticleType type, ArticleStatus status, String keyword, int page, int size
    ) {
        return content.list(type, status, keyword, page, size);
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

    public List<ContentAdministrationView.ReviewChapter> getReviewChapters(long articleId, List<Long> chapterIds) {
        return review.chapters(articleId, chapterIds);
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
        List<ManageContentUseCase.ChapterRevision> chapters = request.getChapters() == null
                ? List.of()
                : request.getChapters().stream()
                        .map(item -> new ManageContentUseCase.ChapterRevision(
                                item.getChapterId(), item.getTitle(), item.getBodyHtml()))
                        .toList();
        ManageContentUseCase.GameMetadataRevision gameMetadata = request.getGameMetadata() == null
                ? null
                : new ManageContentUseCase.GameMetadataRevision(
                        request.getGameMetadata().getDeveloper(),
                        request.getGameMetadata().getEngine(),
                        request.getGameMetadata().getReleaseDate());
        ManageContentUseCase.MusicMetadataRevision musicMetadata = request.getMusicMetadata() == null
                ? null
                : new ManageContentUseCase.MusicMetadataRevision(
                        request.getMusicMetadata().getAlbumTitle(),
                        request.getMusicMetadata().getAlbumArtist(),
                        request.getMusicMetadata().getReleaseDate());
        ContentDownloadSettings downloads = request.getDownloads() == null
                ? null
                : new ContentDownloadSettings(
                        request.getDownloads().getResources() == null
                                ? List.of()
                                : request.getDownloads().getResources().stream()
                                        .map(item -> new ContentDownloadSettings.Resource(
                                                item.getAssetId(), item.getPolicy()))
                                        .toList(),
                        request.getDownloads().getEbookPolicy());
        List<ManageContentUseCase.GameLinkPolicyRevision> gameLinkPolicies = request.getGameLinkPolicies() == null
                ? List.of()
                : request.getGameLinkPolicies().stream()
                        .map(item -> new ManageContentUseCase.GameLinkPolicyRevision(
                                item.getLinkId(), item.getDownloadPolicy()))
                        .toList();
        return content.revise(articleId, new ManageContentUseCase.ReviewRevision(
                request.getTitle(), request.getSummary(), request.getBodyHtml(), request.getCoverAssetId(),
                request.getRating(), request.getVisibility(),
                request.getTags(), request.getTaxonomyTermIds(),
                request.getAttachments().stream().map(item ->
                        new ManageContentUseCase.ReviewAttachment(item.getAssetId(), item.getRole(), item.getCaption())).toList(),
                request.getMediaReplacements().stream().map(item ->
                        new ManageContentUseCase.MediaReplacement(item.getOldAssetId(), item.getNewAssetId())).toList(),
                chapters, gameMetadata, musicMetadata, request.getGalleryLayout(),
                downloads, gameLinkPolicies, request.getNote(), request.getVersion()), reviewerId);
    }
}
