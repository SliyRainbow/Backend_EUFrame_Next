package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.in.ManageContentUseCase;
import com.eypasoft.euframe.content.application.port.out.ArticleRevisionPort;
import com.eypasoft.euframe.content.application.port.out.ContentAdministrationPort;
import com.eypasoft.euframe.content.application.port.out.ContentReviewNotificationPort;
import com.eypasoft.euframe.content.application.port.out.RichTextSanitizerPort;
import com.eypasoft.euframe.content.domain.model.ArticleRevisionStatus;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ContentAdministrationServiceTest {
    private ContentAdministrationPort content;
    private ArticleRevisionPort revisions;
    private ArticleRevisionApplier revisionApplier;
    private RichTextSanitizerPort sanitizer;
    private ContentReviewNotificationPort notifications;
    private ContentAdministrationService service;

    @BeforeEach
    void setUp() {
        content = mock(ContentAdministrationPort.class);
        revisions = mock(ArticleRevisionPort.class);
        revisionApplier = mock(ArticleRevisionApplier.class);
        sanitizer = mock(RichTextSanitizerPort.class);
        notifications = mock(ContentReviewNotificationPort.class);
        when(sanitizer.embeddedImages(any())).thenReturn(RichTextSanitizerPort.EmbeddedImages.NONE);
        service = new ContentAdministrationService(content, revisions, revisionApplier, sanitizer, notifications);
    }

    @Test
    void approvingASubmissionPublishesItAndTellsTheAuthor() {
        when(content.findReviewTarget(11L)).thenReturn(Optional.of(target(ArticleStatus.IN_REVIEW, 2L, null)));
        when(content.hasPublishableMedia(11L, ArticleType.LITERATURE)).thenReturn(true);
        when(content.updateReview(11L, ArticleStatus.PUBLISHED, null, 7L, 2L)).thenReturn(1);

        service.review(11L, ManageContentUseCase.ReviewDecision.APPROVE, "ignored", "ignored", "看过了", 2L, 7L);

        verify(content).appendReviewEvent(11L, 7L, "APPROVE", ArticleStatus.IN_REVIEW, ArticleStatus.PUBLISHED,
                null, null, "看过了", false);
        verify(notifications).publish(notice(ContentReviewNotificationPort.Outcome.APPROVED, "小说", null));
        verifyNoInteractions(revisionApplier);
    }

    @Test
    void rejectingASubmissionNeedsACategoryAndAReasonForTheAuthor() {
        when(content.findReviewTarget(11L)).thenReturn(Optional.of(target(ArticleStatus.IN_REVIEW, 2L, null)));
        when(content.updateReview(11L, ArticleStatus.REJECTED, "错字太多", 7L, 2L)).thenReturn(1);

        assertThrows(BusinessException.class, () -> service.review(11L,
                ManageContentUseCase.ReviewDecision.REJECT, null, "错字太多", null, 2L, 7L));
        assertThrows(BusinessException.class, () -> service.review(11L,
                ManageContentUseCase.ReviewDecision.REJECT, "quality", " ", null, 2L, 7L));
        service.review(11L, ManageContentUseCase.ReviewDecision.REJECT, "quality", "错字太多", null, 2L, 7L);

        verify(content).appendReviewEvent(11L, 7L, "REJECT", ArticleStatus.IN_REVIEW, ArticleStatus.REJECTED,
                "QUALITY", "错字太多", null, false);
        verify(notifications).publish(notice(ContentReviewNotificationPort.Outcome.REJECTED, "小说", "错字太多"));
    }

    @Test
    void aNovelWithoutChaptersCannotBeApproved() {
        when(content.findReviewTarget(11L)).thenReturn(Optional.of(target(ArticleStatus.IN_REVIEW, 2L, null)));
        when(content.hasPublishableMedia(11L, ArticleType.LITERATURE)).thenReturn(false);

        BusinessException refused = assertThrows(BusinessException.class, () -> service.review(11L,
                ManageContentUseCase.ReviewDecision.APPROVE, null, null, null, 2L, 7L));

        assertTrue(refused.getMessage().contains("章节"));
        verify(content, never()).updateReview(anyLong(), any(), any(), anyLong(), anyLong());
        verifyNoInteractions(notifications);
    }

    /** 审核员看到的是旧版本（作者又保存过、或别的审核员处理过）：不动任何数据 */
    @Test
    void aStaleVersionIsAConflict() {
        when(content.findReviewTarget(11L)).thenReturn(Optional.of(target(ArticleStatus.IN_REVIEW, 3L, null)));

        BusinessException conflict = assertThrows(BusinessException.class, () -> service.review(11L,
                ManageContentUseCase.ReviewDecision.APPROVE, null, null, null, 2L, 7L));

        assertEquals(409, conflict.getCode());
        verify(content, never()).updateReview(anyLong(), any(), any(), anyLong(), anyLong());
    }

    @Test
    void approvingARevisionAppliesItAndKeepsTheWorkPublished() {
        when(content.findReviewTarget(11L)).thenReturn(Optional.of(
                target(ArticleStatus.PUBLISHED, 4L, ArticleRevisionStatus.IN_REVIEW)));
        when(revisionApplier.apply(11L, 4L)).thenReturn("小说（修订）");

        service.review(11L, ManageContentUseCase.ReviewDecision.APPROVE, null, null, null, 4L, 7L);

        verify(content, never()).updateReview(anyLong(), any(), any(), anyLong(), anyLong());
        verify(content).appendReviewEvent(11L, 7L, "APPROVE", ArticleStatus.PUBLISHED, ArticleStatus.PUBLISHED,
                null, null, null, true);
        verify(notifications).publish(notice(ContentReviewNotificationPort.Outcome.REVISION_APPROVED, "小说（修订）", null));
    }

    @Test
    void rejectingARevisionLeavesTheOnlineVersionAlone() {
        when(content.findReviewTarget(11L)).thenReturn(Optional.of(
                target(ArticleStatus.PUBLISHED, 4L, ArticleRevisionStatus.IN_REVIEW)));
        when(revisions.reject(11L, "新封面侵权", 4L)).thenReturn(OptionalLong.of(5L));

        service.review(11L, ManageContentUseCase.ReviewDecision.REJECT, "copyright", "新封面侵权", null, 4L, 7L);

        verifyNoInteractions(revisionApplier);
        verify(content).appendReviewEvent(11L, 7L, "REJECT", ArticleStatus.PUBLISHED, ArticleStatus.PUBLISHED,
                "COPYRIGHT", "新封面侵权", null, true);
        verify(notifications).publish(notice(ContentReviewNotificationPort.Outcome.REVISION_REJECTED, "小说", "新封面侵权"));
    }

    @Test
    void nothingToReviewOnAPublishedWorkWithoutASubmittedRevision() {
        when(content.findReviewTarget(11L)).thenReturn(Optional.of(
                target(ArticleStatus.PUBLISHED, 4L, ArticleRevisionStatus.DRAFT)));

        BusinessException conflict = assertThrows(BusinessException.class, () -> service.review(11L,
                ManageContentUseCase.ReviewDecision.APPROVE, null, null, null, 4L, 7L));

        assertEquals(409, conflict.getCode());
        verifyNoInteractions(revisionApplier, notifications);
    }

    @Test
    void takingDownReturnsThePublishedWorkToItsAuthorAndKeepsTheirRevision() {
        when(content.findReviewTarget(11L)).thenReturn(Optional.of(
                target(ArticleStatus.PUBLISHED, 4L, ArticleRevisionStatus.IN_REVIEW)));
        when(content.takeDown(11L, "第三章涉及未授权转载", 7L, 4L)).thenReturn(1);

        service.takeDown(11L, "copyright", "第三章涉及未授权转载", "读者举报", 4L, 7L);

        verify(revisions).withdrawFromReview(11L);
        verify(content).appendReviewEvent(11L, 7L, "TAKE_DOWN", ArticleStatus.PUBLISHED, ArticleStatus.REJECTED,
                "COPYRIGHT", "第三章涉及未授权转载", "读者举报", false);
        verify(notifications).publish(notice(ContentReviewNotificationPort.Outcome.TAKEN_DOWN, "小说", "第三章涉及未授权转载"));
    }

    @Test
    void onlyPublishedWorksCanBeTakenDown() {
        when(content.findReviewTarget(11L)).thenReturn(Optional.of(target(ArticleStatus.IN_REVIEW, 2L, null)));

        assertEquals(409, assertThrows(BusinessException.class,
                () -> service.takeDown(11L, "copyright", "原因", null, 2L, 7L)).getCode());
        verify(content, never()).takeDown(anyLong(), any(), anyLong(), anyLong());
    }

    @Test
    void deletingAWorkRecordsWhyAndDropsItsRevision() {
        when(content.findReviewTarget(11L)).thenReturn(Optional.of(target(ArticleStatus.DRAFT, 2L, null)));
        when(content.softDelete(11L, 2L)).thenReturn(1);

        service.delete(11L, "spam", "广告内容", null, 2L, 7L);

        verify(revisions).delete(11L);
        verify(content).appendReviewEvent(11L, 7L, "DELETE", ArticleStatus.DRAFT, ArticleStatus.DRAFT,
                "SPAM", "广告内容", null, false);
        verify(notifications).publish(notice(ContentReviewNotificationPort.Outcome.DELETED, "小说", "广告内容"));
    }

    @Test
    void deletingNeedsAReason() {
        when(content.findReviewTarget(11L)).thenReturn(Optional.of(target(ArticleStatus.DRAFT, 2L, null)));

        assertThrows(BusinessException.class, () -> service.delete(11L, "spam", "  ", null, 2L, 7L));
        verify(content, never()).softDelete(anyLong(), anyLong());
    }

    @Test
    void rejectsRevisionOutsideReviewQueue() {
        when(content.findReviewTarget(11L)).thenReturn(Optional.of(
                target(ArticleStatus.DRAFT, 2L, null)));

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
        when(content.isUsableReviewImage(11L, 23L, 7L)).thenReturn(false);
        assertThrows(BusinessException.class, () -> service.revise(11L,
                revision(2L, 23L, "note"), 7L));
        verifyNoInteractions(sanitizer);
    }

    @Test
    void sanitizesAndAuditsSuccessfulRevision() {
        reviewTarget(2L);
        when(content.isUsableReviewImage(11L, 23L, 7L)).thenReturn(true);
        when(sanitizer.sanitize("<script>x</script><p>body</p>")).thenReturn("<p>body</p>");
        when(content.updateReviewRevision(11L, "title", "summary", "<p>body</p>", 23L, 2L)).thenReturn(1);

        long version = service.revise(11L, revision(2L, 23L, "fixed metadata"), 7L);

        assertEquals(3L, version);
        verify(content).replaceReviewTags(11L, List.of());
        verify(content).replaceReviewAttachments(11L, List.of());
        verify(content).replaceBodyImages(11L, List.of());
        verify(content).appendReviewEvent(11L, 7L, "REVISE", ArticleStatus.IN_REVIEW,
                ArticleStatus.IN_REVIEW, "MODERATOR_REVISION", null, "fixed metadata", false);
    }

    @Test
    void rebuildsBodyImageRegistrationsFromTheRevisedBody() {
        reviewTarget(2L);
        when(sanitizer.sanitize(any())).thenReturn("<p>body</p>");
        when(sanitizer.embeddedImages("<p>body</p>")).thenReturn(
                new RichTextSanitizerPort.EmbeddedImages(3, List.of(51L, 52L)));
        when(content.isUsableReviewImage(11L, 51L, 7L)).thenReturn(true);
        when(content.isUsableReviewImage(11L, 52L, 7L)).thenReturn(true);
        when(content.updateReviewRevision(11L, "title", "summary", "<p>body</p>", null, 2L)).thenReturn(1);

        service.revise(11L, revision(2L, null, "note"), 7L);

        verify(content).replaceBodyImages(11L, List.of(51L, 52L));
    }

    @Test
    void rejectsBodyImagesThatAreNotUsableBeforeWriting() {
        reviewTarget(2L);
        when(sanitizer.sanitize(any())).thenReturn("<p>body</p>");
        when(sanitizer.embeddedImages("<p>body</p>")).thenReturn(
                new RichTextSanitizerPort.EmbeddedImages(1, List.of(51L)));
        when(content.isUsableReviewImage(11L, 51L, 7L)).thenReturn(false);

        assertThrows(BusinessException.class, () -> service.revise(11L, revision(2L, null, "note"), 7L));

        verify(content, never()).updateReviewRevision(anyLong(), any(), any(), any(), any(), anyLong());
        verify(content, never()).replaceBodyImages(anyLong(), any());
    }

    @Test
    void revisesPublishedContentWithoutChangingItsPublicationStatus() {
        when(content.findReviewTarget(11L)).thenReturn(Optional.of(
                target(ArticleStatus.PUBLISHED, 4L, null)));
        when(sanitizer.sanitize(any())).thenReturn("<p>body</p>");
        when(content.updateReviewRevision(11L, "title", "summary", "<p>body</p>", null, 4L)).thenReturn(1);

        long version = service.revise(11L, revision(4L, null, "correct published article"), 7L);

        assertEquals(5L, version);
        verify(content).appendReviewEvent(11L, 7L, "REVISE", ArticleStatus.PUBLISHED,
                ArticleStatus.PUBLISHED, "MODERATOR_REVISION", null, "correct published article", false);
    }

    @Test
    void refusesToReviseLiveContentWhileItsRevisionAwaitsReview() {
        when(content.findReviewTarget(11L)).thenReturn(Optional.of(
                target(ArticleStatus.PUBLISHED, 4L, ArticleRevisionStatus.IN_REVIEW)));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.revise(11L, revision(4L, null, "fix typo"), 7L));

        assertEquals(409, error.getCode());
        verify(content, never()).updateReviewRevision(anyLong(), any(), any(), any(), any(), anyLong());
    }

    @Test
    void treatsZeroUpdatedRowsAsOptimisticLockConflict() {
        reviewTarget(2L);
        when(sanitizer.sanitize(any())).thenReturn("<p>body</p>");
        when(content.updateReviewRevision(11L, "title", "summary", "<p>body</p>", null, 2L)).thenReturn(0);
        BusinessException error = assertThrows(BusinessException.class, () -> service.revise(11L,
                revision(2L, null, "note"), 7L));
        assertEquals(409, error.getCode());
        verify(content, never()).appendReviewEvent(anyLong(), anyLong(), any(), any(), any(), any(), any(), any(), anyBoolean());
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
                ArticleStatus.IN_REVIEW, "MODERATOR_REVISION", null, "补充标签与附件，并更换媒体文件", false);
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

    private static ContentAdministrationPort.ReviewTarget target(
            ArticleStatus status, long version, ArticleRevisionStatus revisionStatus
    ) {
        return new ContentAdministrationPort.ReviewTarget(11L, 9L, ArticleType.LITERATURE, status, version, "小说", revisionStatus);
    }

    private static ContentReviewNotificationPort.ReviewNotice notice(
            ContentReviewNotificationPort.Outcome outcome, String title, String reason
    ) {
        return new ContentReviewNotificationPort.ReviewNotice(9L, 11L, ArticleType.LITERATURE, title, outcome, reason);
    }

    private void reviewTarget(long version) {
        when(content.findReviewTarget(11L)).thenReturn(Optional.of(target(ArticleStatus.IN_REVIEW, version, null)));
    }

    private ManageContentUseCase.ReviewRevision revision(long version, Long coverAssetId, String note) {
        return new ManageContentUseCase.ReviewRevision("title", "summary",
                "<script>x</script><p>body</p>", coverAssetId,
                List.of(), List.of(), List.of(), note, version);
    }
}
