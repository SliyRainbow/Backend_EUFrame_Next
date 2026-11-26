package com.eypasoft.euframe.admin.service;

import com.eypasoft.euframe.admin.dto.AdminDTO;
import com.eypasoft.euframe.content.application.port.in.ContentReviewQuery;
import com.eypasoft.euframe.content.application.port.in.ManageContentUseCase;
import com.eypasoft.euframe.content.domain.model.ArticleVisibility;
import com.eypasoft.euframe.content.domain.model.ContentDownloadSettings;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.content.domain.model.DownloadPolicy;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class AdminContentServiceTest {

    @Test
    void mapsApproveAndRejectActionsToContentContract() {
        ManageContentUseCase content = mock(ManageContentUseCase.class);
        AdminContentService service = new AdminContentService(content, mock(ContentReviewQuery.class));

        AdminDTO.ReviewRequest approve = new AdminDTO.ReviewRequest();
        approve.setAction("APPROVE");
        approve.setReason(null);
        approve.setVersion(2L);
        service.review(11L, approve, 7L);

        AdminDTO.ReviewRequest reject = new AdminDTO.ReviewRequest();
        reject.setAction("reject");
        reject.setReasonCode("COPYRIGHT");
        reject.setReason("copyright");
        reject.setVersion(3L);
        service.review(12L, reject, 7L);

        verify(content).review(11L, ManageContentUseCase.ReviewDecision.APPROVE, null, null, null, 2L, 7L);
        verify(content).review(12L, ManageContentUseCase.ReviewDecision.REJECT, "COPYRIGHT", "copyright", null, 3L, 7L);
    }

    @Test
    void mapsTakeDownAndDeletionToContentContract() {
        ManageContentUseCase content = mock(ManageContentUseCase.class);
        AdminContentService service = new AdminContentService(content, mock(ContentReviewQuery.class));
        AdminDTO.ContentActionRequest request = new AdminDTO.ContentActionRequest();
        request.setReasonCode("COPYRIGHT");
        request.setReason("未授权转载");
        request.setNote("读者举报");
        request.setVersion(5L);

        service.takeDown(11L, request, 7L);
        service.delete(12L, request, 7L);

        verify(content).takeDown(11L, "COPYRIGHT", "未授权转载", "读者举报", 5L, 7L);
        verify(content).delete(12L, "COPYRIGHT", "未授权转载", "读者举报", 5L, 7L);
    }

    @Test
    void mapsModeratorRevisionToContentContract() {
        ManageContentUseCase content = mock(ManageContentUseCase.class);
        AdminContentService service = new AdminContentService(content, mock(ContentReviewQuery.class));
        AdminDTO.ReviewRevisionRequest request = new AdminDTO.ReviewRevisionRequest();
        request.setTitle("revised title");
        request.setSummary("summary");
        request.setBodyHtml("<p>body</p>");
        request.setCoverAssetId(23L);
        request.setNote("fixed title and cover");
        request.setVersion(4L);

        service.revise(11L, request, 7L);

        verify(content).revise(11L, new ManageContentUseCase.ReviewRevision(
                "revised title", "summary", "<p>body</p>", 23L,
                List.of(), List.of(), List.of(), "fixed title and cover", 4L), 7L);
    }

    @Test
    void mapsChapterAndGameMetadataRevisionAndBatchChapters() {
        ManageContentUseCase content = mock(ManageContentUseCase.class);
        ContentReviewQuery review = mock(ContentReviewQuery.class);
        AdminContentService service = new AdminContentService(content, review);

        service.getReviewChapters(11L, List.of(101L, 102L));
        verify(review).chapters(11L, List.of(101L, 102L));

        AdminDTO.ReviewChapterRevisionRequest chapter = new AdminDTO.ReviewChapterRevisionRequest();
        chapter.setChapterId(101L);
        chapter.setTitle("第一章");
        chapter.setBodyHtml("<p>正文</p>");
        AdminDTO.GameMetadataRevisionRequest gameMetadata = new AdminDTO.GameMetadataRevisionRequest();
        gameMetadata.setDeveloper("溯光工作室");
        gameMetadata.setEngine("Unity");
        gameMetadata.setReleaseDate(LocalDate.of(2026, 8, 15));

        AdminDTO.ReviewRevisionRequest request = new AdminDTO.ReviewRevisionRequest();
        request.setTitle("revised title");
        request.setSummary("summary");
        request.setBodyHtml("<p>body</p>");
        request.setRating(ContentRating.MATURE);
        request.setChapters(List.of(chapter));
        request.setGameMetadata(gameMetadata);
        request.setNote("补充章节与规格");
        request.setVersion(4L);

        service.revise(11L, request, 7L);

        verify(content).revise(11L, new ManageContentUseCase.ReviewRevision(
                "revised title", "summary", "<p>body</p>", null, ContentRating.MATURE,
                List.of(), List.of(), List.of(),
                List.of(new ManageContentUseCase.ChapterRevision(101L, "第一章", "<p>正文</p>")),
                new ManageContentUseCase.GameMetadataRevision("溯光工作室", "Unity", LocalDate.of(2026, 8, 15)),
                "补充章节与规格", 4L), 7L);
    }

    @Test
    void mapsDownloadsTaxonomyAndExtendedMetadataRevision() {
        ManageContentUseCase content = mock(ManageContentUseCase.class);
        AdminContentService service = new AdminContentService(content, mock(ContentReviewQuery.class));

        AdminDTO.DownloadResourceRequest downloadResource = new AdminDTO.DownloadResourceRequest();
        downloadResource.setAssetId(301L);
        downloadResource.setPolicy(DownloadPolicy.REPLY);
        AdminDTO.ReviewDownloadsRequest downloads = new AdminDTO.ReviewDownloadsRequest();
        downloads.setResources(List.of(downloadResource));
        downloads.setEbookPolicy(DownloadPolicy.SIGNIN);

        AdminDTO.GameLinkPolicyRevisionRequest linkPolicy = new AdminDTO.GameLinkPolicyRevisionRequest();
        linkPolicy.setLinkId(501L);
        linkPolicy.setDownloadPolicy(DownloadPolicy.PASS);

        AdminDTO.MusicMetadataRevisionRequest music = new AdminDTO.MusicMetadataRevisionRequest();
        music.setAlbumTitle("专辑");
        music.setAlbumArtist("群星");
        music.setReleaseDate(LocalDate.of(2026, 6, 1));

        AdminDTO.ReviewRevisionRequest request = new AdminDTO.ReviewRevisionRequest();
        request.setTitle("revised title");
        request.setSummary("summary");
        request.setBodyHtml("<p>body</p>");
        request.setVisibility(ArticleVisibility.UNLISTED);
        request.setTaxonomyTermIds(List.of(12L, 15L));
        request.setMusicMetadata(music);
        request.setGalleryLayout("GRID");
        request.setDownloads(downloads);
        request.setGameLinkPolicies(List.of(linkPolicy));
        request.setNote("更新下载权限与分类");
        request.setVersion(6L);

        service.revise(11L, request, 7L);

        verify(content).revise(11L, new ManageContentUseCase.ReviewRevision(
                "revised title", "summary", "<p>body</p>", null,
                null, ArticleVisibility.UNLISTED,
                List.of(), List.of(12L, 15L),
                List.of(), List.of(),
                List.of(), null,
                new ManageContentUseCase.MusicMetadataRevision("专辑", "群星", LocalDate.of(2026, 6, 1)),
                "GRID",
                new ContentDownloadSettings(
                        List.of(new ContentDownloadSettings.Resource(301L, DownloadPolicy.REPLY)),
                        DownloadPolicy.SIGNIN),
                List.of(new ManageContentUseCase.GameLinkPolicyRevision(501L, DownloadPolicy.PASS)),
                "更新下载权限与分类", 6L), 7L);
    }
}
