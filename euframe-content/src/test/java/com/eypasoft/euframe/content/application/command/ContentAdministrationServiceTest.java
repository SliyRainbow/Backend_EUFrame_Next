package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.in.ManageContentUseCase;
import com.eypasoft.euframe.content.application.port.out.ContentAdministrationPort;
import com.eypasoft.euframe.content.application.port.out.RichTextSanitizerPort;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class ContentAdministrationServiceTest {
    private ContentAdministrationPort content;
    private RichTextSanitizerPort sanitizer;
    private ContentAdministrationService service;

    @BeforeEach
    void setUp() {
        content = mock(ContentAdministrationPort.class);
        sanitizer = mock(RichTextSanitizerPort.class);
        service = new ContentAdministrationService(content, sanitizer);
    }

    @Test
    void rejectsRevisionOutsideReviewQueue() {
        when(content.findReviewTarget(11L)).thenReturn(Optional.of(
                new ContentAdministrationPort.ReviewTarget(11L, ArticleType.LITERATURE, ArticleStatus.DRAFT, 2L)));

        BusinessException error = assertThrows(BusinessException.class, () -> service.revise(11L,
                revision(2L, null, "note"), 7L));

        assertEquals(409, error.getCode());
        verifyNoInteractions(sanitizer);
    }

    @Test
    void rejectsStaleRevision() {
        reviewTarget(3L);
        BusinessException error = assertThrows(BusinessException.class, () -> service.revise(11L,
                revision(2L, null, "note"), 7L));
        assertEquals(409, error.getCode());
    }

    @Test
    void requiresInternalRevisionNote() {
        reviewTarget(2L);
        assertThrows(BusinessException.class, () -> service.revise(11L,
                revision(2L, null, "  "), 7L));
        verifyNoInteractions(sanitizer);
    }

    @Test
    void rejectsCoverThatDoesNotBelongToSubmission() {
        reviewTarget(2L);
        when(content.isUsableReviewCover(11L, 23L, 7L)).thenReturn(false);
        assertThrows(BusinessException.class, () -> service.revise(11L,
                revision(2L, 23L, "note"), 7L));
        verifyNoInteractions(sanitizer);
    }

    @Test
    void sanitizesAndAuditsSuccessfulRevision() {
        reviewTarget(2L);
        when(content.isUsableReviewCover(11L, 23L, 7L)).thenReturn(true);
        when(sanitizer.sanitize("<script>x</script><p>body</p>")).thenReturn("<p>body</p>");
        when(content.updateReviewRevision(11L, "title", "summary", "<p>body</p>", 23L, 2L)).thenReturn(1);

        long version = service.revise(11L, revision(2L, 23L, "fixed metadata"), 7L);

        assertEquals(3L, version);
        verify(content).replaceReviewTags(11L, List.of());
        verify(content).replaceReviewAttachments(11L, List.of());
        verify(content).appendReviewEvent(11L, 7L, "REVISE", ArticleStatus.IN_REVIEW,
                ArticleStatus.IN_REVIEW, "MODERATOR_REVISION", null, "fixed metadata");
    }

    @Test
    void revisesPublishedContentWithoutChangingItsPublicationStatus() {
        when(content.findReviewTarget(11L)).thenReturn(Optional.of(
                new ContentAdministrationPort.ReviewTarget(11L, ArticleType.LITERATURE, ArticleStatus.PUBLISHED, 4L)));
        when(sanitizer.sanitize(any())).thenReturn("<p>body</p>");
        when(content.updateReviewRevision(11L, "title", "summary", "<p>body</p>", null, 4L)).thenReturn(1);

        long version = service.revise(11L, revision(4L, null, "correct published article"), 7L);

        assertEquals(5L, version);
        verify(content).appendReviewEvent(11L, 7L, "REVISE", ArticleStatus.PUBLISHED,
                ArticleStatus.PUBLISHED, "MODERATOR_REVISION", null, "correct published article");
    }

    @Test
    void treatsZeroUpdatedRowsAsOptimisticLockConflict() {
        reviewTarget(2L);
        when(sanitizer.sanitize(any())).thenReturn("<p>body</p>");
        when(content.updateReviewRevision(11L, "title", "summary", "<p>body</p>", null, 2L)).thenReturn(0);
        BusinessException error = assertThrows(BusinessException.class, () -> service.revise(11L,
                revision(2L, null, "note"), 7L));
        assertEquals(409, error.getCode());
        verify(content, never()).appendReviewEvent(anyLong(), anyLong(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void replacesTagsAttachmentsAndMediaInOneAuditedRevision() {
        reviewTarget(5L);
        when(content.isUsableReviewAsset(11L, 31L, 7L)).thenReturn(true);
        when(content.isCompatibleReviewReplacement(11L, 41L, 42L, 7L)).thenReturn(true);
        when(sanitizer.sanitize(any())).thenReturn("<p>body</p>");
        when(content.updateReviewRevision(11L, "title", "summary", "<p>body</p>", null, 5L)).thenReturn(1);
        ManageContentUseCase.ReviewRevision revision = new ManageContentUseCase.ReviewRevision(
                "title", "summary", "<p>body</p>", null,
                List.of(" Nuxt " , "nuxt", "Spring Boot"),
                List.of(new ManageContentUseCase.ReviewAttachment(31L, "attachment", "说明文档")),
                List.of(new ManageContentUseCase.MediaReplacement(41L, 42L)),
                "补充标签与附件，并更换媒体文件", 5L);

        assertEquals(6L, service.revise(11L, revision, 7L));

        verify(content).replaceReviewTags(11L, List.of("Nuxt", "Spring Boot"));
        verify(content).replaceReviewAttachments(11L, List.of(
                new ContentAdministrationPort.ReviewAttachment(31L, "ATTACHMENT", "说明文档")));
        verify(content).replaceReviewAsset(11L, 41L, 42L);
        verify(content).appendReviewEvent(11L, 7L, "REVISE", ArticleStatus.IN_REVIEW,
                ArticleStatus.IN_REVIEW, "MODERATOR_REVISION", null, "补充标签与附件，并更换媒体文件");
    }

    @Test
    void rejectsUsingOneNewAssetForMultipleMediaReferences() {
        reviewTarget(2L);
        when(content.isCompatibleReviewReplacement(11L, 41L, 50L, 7L)).thenReturn(true);
        ManageContentUseCase.ReviewRevision revision = new ManageContentUseCase.ReviewRevision(
                "title", "summary", "<p>body</p>", null, List.of(), List.of(),
                List.of(new ManageContentUseCase.MediaReplacement(41L, 50L),
                        new ManageContentUseCase.MediaReplacement(42L, 50L)), "note", 2L);

        assertThrows(BusinessException.class, () -> service.revise(11L, revision, 7L));

        verify(content, never()).updateReviewRevision(anyLong(), any(), any(), any(), any(), anyLong());
    }

    private void reviewTarget(long version) {
        when(content.findReviewTarget(11L)).thenReturn(Optional.of(
                new ContentAdministrationPort.ReviewTarget(11L, ArticleType.LITERATURE, ArticleStatus.IN_REVIEW, version)));
    }

    private ManageContentUseCase.ReviewRevision revision(long version, Long coverAssetId, String note) {
        return new ManageContentUseCase.ReviewRevision("title", "summary",
                "<script>x</script><p>body</p>", coverAssetId,
                List.of(), List.of(), List.of(), note, version);
    }
}
