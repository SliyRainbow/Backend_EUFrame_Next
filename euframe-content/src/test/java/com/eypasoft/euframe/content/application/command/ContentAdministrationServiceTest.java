package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.api.ManageContentUseCase;
import com.eypasoft.euframe.content.application.port.out.ArticleRevisionPort;
import com.eypasoft.euframe.content.application.port.out.ContentAdministrationPort;
import com.eypasoft.euframe.content.application.port.out.ContentReviewNotificationPort;
import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.content.application.port.out.RichTextSanitizerPort;
import com.eypasoft.euframe.content.application.port.out.TaxonomyCatalogPort;
import com.eypasoft.euframe.content.api.query.ContentTaxonomyView;
import com.eypasoft.euframe.content.api.model.ArticleRevisionStatus;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ArticleVisibility;
import com.eypasoft.euframe.content.api.model.ContentDownloadSettings;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.api.model.DownloadPolicy;
import com.eypasoft.euframe.content.domain.model.GalleryLayout;
import com.eypasoft.euframe.content.api.model.LyricsFormat;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.content.api.model.MediaAssetStatus;
import com.eypasoft.euframe.content.api.model.MediaKind;
import com.eypasoft.euframe.content.api.model.SubtitleFormat;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import org.mockito.ArgumentCaptor;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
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

        assertEquals(409, conflict.getStatus());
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

        assertEquals(409, conflict.getStatus());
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
                () -> service.takeDown(11L, "copyright", "原因", null, 2L, 7L)).getStatus());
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

        assertEquals(409, error.getStatus());
        verifyNoInteractions(sanitizer);
    }

    @Test
    void rejectsStaleRevision() {
        reviewTarget(3L);
        BusinessException error = assertThrows(BusinessException.class, () -> service.revise(11L,
                revision(2L, null, "note"), 7L));
        assertEquals(409, error.getStatus());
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
        when(content.findUsableReviewImageIds(11L, Set.of(23L), 7L)).thenReturn(Set.of());
        assertThrows(BusinessException.class, () -> service.revise(11L,
                revision(2L, 23L, "note"), 7L));
        verify(content, never()).updateReviewRevision(anyLong(), any(), any(), any(), any(), any(), anyLong());
    }

    @Test
    void sanitizesAndAuditsSuccessfulRevision() {
        reviewTarget(2L);
        when(content.findUsableReviewImageIds(11L, Set.of(23L), 7L)).thenReturn(Set.of(23L));
        when(sanitizer.sanitize("<script>x</script><p>body</p>")).thenReturn("<p>body</p>");
        when(content.updateReviewRevision(11L, "title", "summary", "<p>body</p>", 23L, ContentRating.TEEN, 2L)).thenReturn(1);

        ManageContentUseCase.ReviewRevision ratedRevision = new ManageContentUseCase.ReviewRevision(
                "title", "summary", "<script>x</script><p>body</p>", 23L, ContentRating.TEEN,
                List.of(), List.of(), null, "fixed metadata and rating", 2L
        );
        long version = service.revise(11L, ratedRevision, 7L);

        assertEquals(3L, version);
        verify(content).replaceReviewTags(11L, List.of());
        verify(content).replaceBodyImages(11L, List.of());
        verify(content).appendReviewEvent(11L, 7L, "REVISE", ArticleStatus.IN_REVIEW,
                ArticleStatus.IN_REVIEW, "MODERATOR_REVISION", null, "fixed metadata and rating", false);
    }

    @Test
    void rebuildsBodyImageRegistrationsFromTheRevisedBody() {
        reviewTarget(2L);
        when(sanitizer.sanitize(any())).thenReturn("<p>body</p>");
        when(sanitizer.embeddedImages("<p>body</p>")).thenReturn(
                new RichTextSanitizerPort.EmbeddedImages(3, List.of(51L, 52L)));
        when(content.findUsableReviewImageIds(11L, Set.of(51L, 52L), 7L)).thenReturn(Set.of(51L, 52L));
        when(content.updateReviewRevision(11L, "title", "summary", "<p>body</p>", null, null, 2L)).thenReturn(1);

        service.revise(11L, revision(2L, null, "note"), 7L);

        verify(content).replaceBodyImages(11L, List.of(51L, 52L));
    }

    @Test
    void rejectsBodyImagesThatAreNotUsableBeforeWriting() {
        reviewTarget(2L);
        when(sanitizer.sanitize(any())).thenReturn("<p>body</p>");
        when(sanitizer.embeddedImages("<p>body</p>")).thenReturn(
                new RichTextSanitizerPort.EmbeddedImages(1, List.of(51L)));
        when(content.findUsableReviewImageIds(11L, Set.of(51L), 7L)).thenReturn(Set.of());

        assertThrows(BusinessException.class, () -> service.revise(11L, revision(2L, null, "note"), 7L));

        verify(content, never()).updateReviewRevision(anyLong(), any(), any(), any(), any(), any(), anyLong());
        verify(content, never()).replaceBodyImages(anyLong(), any());
    }

    @Test
    void revisesPublishedContentWithoutChangingItsPublicationStatus() {
        when(content.findReviewTarget(11L)).thenReturn(Optional.of(
                target(ArticleStatus.PUBLISHED, 4L, null)));
        when(sanitizer.sanitize(any())).thenReturn("<p>body</p>");
        when(content.updateReviewRevision(11L, "title", "summary", "<p>body</p>", null, null, 4L)).thenReturn(1);

        long version = service.revise(11L, revision(4L, null, "correct published article"), 7L);

        assertEquals(5L, version);
        verify(content).appendReviewEvent(11L, 7L, "REVISE", ArticleStatus.PUBLISHED,
                ArticleStatus.PUBLISHED, "MODERATOR_REVISION", null, "correct published article", false);
    }

    @Test
    void revisesPendingRevisionInPlaceWithoutMutatingLivePublishedArticle() {
        when(content.findReviewTarget(11L)).thenReturn(Optional.of(
                target(ArticleStatus.PUBLISHED, 4L, ArticleRevisionStatus.IN_REVIEW)));
        CreateContentArticleCommand storedCommand = new CreateContentArticleCommand(
                ArticleType.LITERATURE,
                null,
                ArticleVisibility.PUBLIC,
                "旧修订标题",
                "旧修订简介",
                "<p>导读</p>",
                null,
                ContentRating.GENERAL,
                List.of("奇幻"),
                List.of(),
                new CreateContentArticleCommand.LiteratureCommand(List.of(
                        new CreateContentArticleCommand.LiteratureChapterCommand(101L, "第一章", null),
                        new CreateContentArticleCommand.LiteratureChapterCommand(102L, "第二章（违规）", "<p>违规内容</p>"),
                        new CreateContentArticleCommand.LiteratureChapterCommand(null, "第三章（新加）", "<p>初稿</p>")
                )),
                null
        );
        when(revisions.find(11L)).thenReturn(Optional.of(new ArticleRevisionPort.StoredRevision(
                ArticleRevisionStatus.IN_REVIEW, storedCommand, null, Instant.parse("2026-12-01T00:00:00Z"), Instant.parse("2026-12-01T00:00:00Z")
        )));
        when(sanitizer.sanitize("<p>修饰后的导读</p>")).thenReturn("<p>修饰后的导读</p>");
        when(sanitizer.sanitizeBody("<p>修饰后的新章正文</p>")).thenReturn(new RichTextSanitizerPort.SanitizedBody(
                "<p>修饰后的新章正文</p>", "修饰后的新章正文", RichTextSanitizerPort.EmbeddedImages.NONE
        ));
        when(revisions.updateInReview(eq(11L), eq(4L), any())).thenReturn(OptionalLong.of(5L));

        ManageContentUseCase.ReviewRevision moderatorEdit = new ManageContentUseCase.ReviewRevision(
                "新修订标题",
                "新修订简介",
                "<p>修饰后的导读</p>",
                null,
                ContentRating.TEEN,
                ArticleVisibility.PUBLIC,
                List.of("奇幻", "长篇"),
                null,
                List.of(new ManageContentUseCase.ChapterRevision(null, 2, "第三章 正式标题", "<p>修饰后的新章正文</p>")),
                List.of(102L),
                List.of(),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                "移除违规第二章并润色新提交的第三章",
                4L
        );

        long nextVersion = service.revise(11L, moderatorEdit, 7L);

        assertEquals(5L, nextVersion);
        verify(content, never()).updateReviewRevision(anyLong(), any(), any(), any(), any(), any(), anyLong());
        ArgumentCaptor<CreateContentArticleCommand> captor = ArgumentCaptor.forClass(CreateContentArticleCommand.class);
        verify(revisions).updateInReview(eq(11L), eq(4L), captor.capture());
        CreateContentArticleCommand saved = captor.getValue();
        assertEquals("新修订标题", saved.title());
        assertEquals(ContentRating.TEEN, saved.rating());
        CreateContentArticleCommand.LiteratureCommand savedLit = (CreateContentArticleCommand.LiteratureCommand) saved.content();
        assertEquals(2, savedLit.chapters().size());
        assertEquals(101L, savedLit.chapters().get(0).chapterId());
        assertNull(savedLit.chapters().get(0).bodyHtml());
        assertNull(savedLit.chapters().get(1).chapterId());
        assertEquals("第三章 正式标题", savedLit.chapters().get(1).title());
        assertEquals("<p>修饰后的新章正文</p>", savedLit.chapters().get(1).bodyHtml());
        verify(content).appendReviewEvent(11L, 7L, "REVISE", ArticleStatus.PUBLISHED,
                ArticleStatus.PUBLISHED, "MODERATOR_REVISION", null, "移除违规第二章并润色新提交的第三章", true);
    }

    @Test
    void removesViolatingChaptersOnLiveOrSubmittedLiteratureAndRejectsSimultaneousEdit() {
        reviewTarget(2L);
        when(sanitizer.sanitize("<p>intro</p>")).thenReturn("<p>intro</p>");
        when(content.updateReviewRevision(11L, "小说", "简介", "<p>intro</p>", null, null, 2L)).thenReturn(1);

        ManageContentUseCase.ReviewRevision conflicting = new ManageContentUseCase.ReviewRevision(
                "小说", "简介", "<p>intro</p>", null, null, null, List.of(), null,
                List.of(new ManageContentUseCase.ChapterRevision(102L, "第二章", "<p>内容</p>")),
                List.of(102L), List.of(), null, null, null, null, null, null, null, null, null, "冲突操作", 2L
        );
        assertThrows(BusinessException.class, () -> service.revise(11L, conflicting, 7L));
        verify(content, never()).removeReviewLiteratureChapters(anyLong(), any());

        ManageContentUseCase.ReviewRevision validRemoval = new ManageContentUseCase.ReviewRevision(
                "小说", "简介", "<p>intro</p>", null, null, null, List.of(), null,
                List.of(), List.of(102L, 105L), List.of(), null, null, null, null, null, null, null, null, null, "移除两章违规章节", 2L
        );
        assertEquals(3L, service.revise(11L, validRemoval, 7L));
        verify(content).removeReviewLiteratureChapters(11L, Set.of(102L, 105L));
    }

    @Test
    void treatsZeroUpdatedRowsAsOptimisticLockConflict() {
        reviewTarget(2L);
        when(sanitizer.sanitize(any())).thenReturn("<p>body</p>");
        when(content.updateReviewRevision(11L, "title", "summary", "<p>body</p>", null, null, 2L)).thenReturn(0);
        BusinessException error = assertThrows(BusinessException.class, () -> service.revise(11L,
                revision(2L, null, "note"), 7L));
        assertEquals(409, error.getStatus());
        verify(content, never()).appendReviewEvent(anyLong(), anyLong(), any(), any(), any(), any(), any(), any(), anyBoolean());
    }

    @Test
    void normalizesDeduplicatedTagsInAuditedRevision() {
        reviewTarget(5L);
        when(sanitizer.sanitize(any())).thenReturn("<p>body</p>");
        when(content.updateReviewRevision(11L, "title", "summary", "<p>body</p>", null, null, 5L)).thenReturn(1);
        ManageContentUseCase.ReviewRevision revision = new ManageContentUseCase.ReviewRevision(
                "title", "summary", "<p>body</p>", null,
                List.of(" Nuxt ", "nuxt", "Spring Boot"),
                "整理规范标签", 5L);

        assertEquals(6L, service.revise(11L, revision, 7L));

        verify(content).replaceReviewTags(11L, List.of("Nuxt", "Spring Boot"));
        verify(content).appendReviewEvent(11L, 7L, "REVISE", ArticleStatus.IN_REVIEW,
                ArticleStatus.IN_REVIEW, "MODERATOR_REVISION", null, "整理规范标签", false);
    }

    @Test
    void revisesStructuredVideoEpisodesSubtitlesAndMusicTracksWithAuthorAndReviewerOwnershipGuard() {
        MediaAssetReader assetReader = mock(MediaAssetReader.class);
        ContentAdministrationService structuredService = new ContentAdministrationService(
                content, revisions, revisionApplier, sanitizer, notifications, null, null, assetReader, null
        );
        when(content.findReviewTarget(61L)).thenReturn(Optional.of(new ContentAdministrationPort.ReviewTarget(
                61L, 9L, ArticleType.VIDEO, ArticleStatus.PUBLISHED, 3L, "剧集", null
        )));
        when(sanitizer.sanitize("<p>body</p>")).thenReturn("<p>body</p>");
        when(content.updateReviewRevision(61L, "剧集精校版", "简介", "<p>body</p>", null, null, 3L)).thenReturn(1);

        MediaAsset authorVideo = readyAsset(501L, 9L, MediaKind.VIDEO, 180_000L);
        MediaAsset reviewerSub = readyAsset(601L, 7L, MediaKind.SUBTITLE, null);
        MediaAsset intruderSub = readyAsset(699L, 999L, MediaKind.SUBTITLE, null);

        when(assetReader.findAllById(Set.of(501L, 699L))).thenReturn(Map.of(501L, authorVideo, 699L, intruderSub));
        ManageContentUseCase.ReviewRevision unauthorizedVideo = new ManageContentUseCase.ReviewRevision(
                "剧集精校版", "简介", "<p>body</p>", null, null, null, List.of(), null,
                List.of(), List.of(), List.of(),
                List.of(new ManageContentUseCase.VideoEpisodeRevision(
                        11L, "第一集", 0, 501L, null,
                        List.of(new ManageContentUseCase.VideoSubtitleRevision(null, 699L, "zh-CN", "中文字幕", SubtitleFormat.ASS, true, 0)))),
                null, null, null, null, null, null, null, null, "尝试引用第三方资产", 3L
        );
        BusinessException forbidden = assertThrows(BusinessException.class, () -> structuredService.revise(61L, unauthorizedVideo, 7L));
        assertEquals(403, forbidden.getStatus());
        verify(content, never()).updateReviewRevision(anyLong(), any(), any(), any(), any(), any(), anyLong());

        when(assetReader.findAllById(Set.of(501L, 601L))).thenReturn(Map.of(501L, authorVideo, 601L, reviewerSub));
        ManageContentUseCase.ReviewRevision validVideo = new ManageContentUseCase.ReviewRevision(
                "剧集精校版", "简介", "<p>body</p>", null, null, null, List.of(), null,
                List.of(), List.of(), List.of(),
                List.of(new ManageContentUseCase.VideoEpisodeRevision(
                        11L, " 第一集 · 精校 ", 0, 501L, null,
                        List.of(new ManageContentUseCase.VideoSubtitleRevision(null, 601L, "zh-CN", " 简体中文 ", SubtitleFormat.ASS, true, 0)))),
                null, null, null, null, null, null, null,
                new ContentDownloadSettings(List.of(
                        new ContentDownloadSettings.Resource(501L, DownloadPolicy.ALLOW),
                        new ContentDownloadSettings.Resource(601L, DownloadPolicy.SIGNIN)
                ), DownloadPolicy.ALLOW),
                "补齐第一集精校 ASS 字幕并开放字幕登录下载", 3L
        );
        assertEquals(4L, structuredService.revise(61L, validVideo, 7L));
        verify(content).replaceReviewVideoContent(61L, new ContentArticleWriteModel.VideoWriteModel(List.of(
                new ContentArticleWriteModel.VideoEpisodeWriteModel(
                        11L, "第一集 · 精校", 0, 501L, null, 180_000L,
                        List.of(new ContentArticleWriteModel.VideoSubtitleWriteModel(
                                null, 601L, "zh-CN", "简体中文", SubtitleFormat.ASS, true, 0)))
        )));
        verify(content).updateReviewDownloads(61L, new ContentDownloadSettings(List.of(
                new ContentDownloadSettings.Resource(501L, DownloadPolicy.ALLOW),
                new ContentDownloadSettings.Resource(601L, DownloadPolicy.SIGNIN)
        ), DownloadPolicy.ALLOW));

        // 音乐单曲结构化修订：更新曲目并绑定审核员补传的 LRC 歌词与时间轴偏移
        when(content.findReviewTarget(62L)).thenReturn(Optional.of(new ContentAdministrationPort.ReviewTarget(
                62L, 9L, ArticleType.MUSIC, ArticleStatus.IN_REVIEW, 1L, "专辑", null
        )));
        when(content.updateReviewRevision(62L, "专辑", "简介", "<p>body</p>", null, null, 1L)).thenReturn(1);
        MediaAsset authorAudio = readyAsset(701L, 9L, MediaKind.AUDIO, 215_000L);
        MediaAsset reviewerLrc = readyAsset(702L, 7L, MediaKind.LYRICS, null);
        when(assetReader.findAllById(Set.of(701L, 702L))).thenReturn(Map.of(701L, authorAudio, 702L, reviewerLrc));

        ManageContentUseCase.ReviewRevision validMusicTracks = new ManageContentUseCase.ReviewRevision(
                "专辑", "简介", "<p>body</p>", null, null, null, List.of(), null,
                List.of(), List.of(), List.of(),
                null,
                List.of(new ManageContentUseCase.MusicTrackRevision(
                        21L, " 归途 ", " 奥克塔维亚 ", 1, 1, 0, 701L, null,
                        List.of(new ManageContentUseCase.MusicLyricsRevision(null, "zh-CN", LyricsFormat.LRC, null, 702L, -300, true)))),
                null, null, null, null, null, null, null, "为第一首补传时间轴对齐 LRC 歌词", 1L
        );
        assertEquals(2L, structuredService.revise(62L, validMusicTracks, 7L));
        verify(content).replaceReviewMusicTracks(62L, List.of(
                new ContentArticleWriteModel.MusicTrackWriteModel(
                        21L, "归途", "奥克塔维亚", 1, 1, 0, 701L, null, 215_000L,
                        List.of(new ContentArticleWriteModel.MusicLyricsWriteModel(
                                null, "zh-CN", LyricsFormat.LRC, null, 702L, -300, true)))
        ));
    }

    @Test
    void revisesLiteratureChaptersAndValidatesEmbeddedImages() {
        reviewTarget(2L);
        when(sanitizer.sanitize("<p>intro</p>")).thenReturn("<p>intro</p>");
        when(sanitizer.sanitizeBody("<p>修订后的第一章正文</p>")).thenReturn(
                new RichTextSanitizerPort.SanitizedBody(
                        "<p>修订后的第一章正文</p>",
                        "修订后的第一章正文",
                        new RichTextSanitizerPort.EmbeddedImages(1, List.of(88L))
                ));
        when(content.findUsableReviewImageIds(11L, Set.of(88L), 7L)).thenReturn(Set.of(88L));
        when(content.updateReviewRevision(11L, "小说", "简介", "<p>intro</p>", null, null, 2L)).thenReturn(1);

        ManageContentUseCase.ReviewRevision revision = new ManageContentUseCase.ReviewRevision(
                "小说", "简介", "<p>intro</p>", null, List.of(),
                List.of(new ManageContentUseCase.ChapterRevision(101L, " 第一章 序幕 ", "<p>修订后的第一章正文</p>")),
                null, "修正第一章错别字", 2L
        );

        assertEquals(3L, service.revise(11L, revision, 7L));

        verify(content).updateReviewLiteratureChapters(11L, List.of(
                new ContentAdministrationPort.RevisedChapter(
                        101L, "第一章 序幕", "<p>修订后的第一章正文</p>", "修订后的第一章正文", 9, List.of(88L)
                )
        ));
    }

    @Test
    void batchesCoverBodyAndChapterImageValidationIntoSingleQueryAndRejectsInvalidAssets() {
        reviewTarget(2L);
        when(sanitizer.sanitize("<p>intro</p>")).thenReturn("<p>intro</p>");
        when(sanitizer.embeddedImages("<p>intro</p>")).thenReturn(
                new RichTextSanitizerPort.EmbeddedImages(2, List.of(51L, 52L)));
        when(sanitizer.sanitizeBody("<p>ch1</p>")).thenReturn(new RichTextSanitizerPort.SanitizedBody(
                "<p>ch1</p>", "ch1", new RichTextSanitizerPort.EmbeddedImages(2, List.of(88L, 52L))));
        when(sanitizer.sanitizeBody("<p>ch2</p>")).thenReturn(new RichTextSanitizerPort.SanitizedBody(
                "<p>ch2</p>", "ch2", new RichTextSanitizerPort.EmbeddedImages(2, List.of(89L, 90L))));
        when(content.updateReviewRevision(11L, "小说", "简介", "<p>intro</p>", 23L, null, 2L)).thenReturn(1);

        Set<Long> allCandidates = Set.of(23L, 51L, 52L, 88L, 89L, 90L);
        when(content.findUsableReviewImageIds(11L, allCandidates, 7L)).thenReturn(allCandidates);

        ManageContentUseCase.ReviewRevision multiImageRevision = new ManageContentUseCase.ReviewRevision(
                "小说", "简介", "<p>intro</p>", 23L, List.of(),
                List.of(
                        new ManageContentUseCase.ChapterRevision(101L, "第一章", "<p>ch1</p>"),
                        new ManageContentUseCase.ChapterRevision(102L, "第二章", "<p>ch2</p>")
                ),
                null, "批量校验封面、正文和章节插图", 2L
        );

        assertEquals(3L, service.revise(11L, multiImageRevision, 7L));
        verify(content, times(1)).findUsableReviewImageIds(11L, allCandidates, 7L);
        verify(content, never()).isUsableReviewImage(anyLong(), anyLong(), anyLong());

        // Reject unauthorized or non-ready asset (90L missing from usable set) with a single bulk query
        when(content.findUsableReviewImageIds(11L, allCandidates, 7L)).thenReturn(Set.of(23L, 51L, 52L, 88L, 89L));
        BusinessException rejected = assertThrows(BusinessException.class,
                () -> service.revise(11L, multiImageRevision, 7L));
        assertTrue(rejected.getMessage().contains("章节插图"));
        verify(content, times(2)).findUsableReviewImageIds(eq(11L), anyCollection(), eq(7L));
        verify(content, times(1)).updateReviewRevision(anyLong(), any(), any(), any(), any(), any(), anyLong());
        verify(content, times(1)).updateReviewLiteratureChapters(anyLong(), any());
    }

    @Test
    void batchesPendingRevisionImagesExcludingStoredRevisionAssetsIntoSingleQuery() {
        when(content.findReviewTarget(11L)).thenReturn(Optional.of(
                target(ArticleStatus.PUBLISHED, 4L, ArticleRevisionStatus.IN_REVIEW)));
        CreateContentArticleCommand storedCommand = new CreateContentArticleCommand(
                ArticleType.LITERATURE,
                null,
                ArticleVisibility.PUBLIC,
                "旧修订标题",
                "旧修订简介",
                "<p>旧导读</p>",
                20L,
                ContentRating.GENERAL,
                List.of(),
                List.of(),
                new CreateContentArticleCommand.LiteratureCommand(List.of(
                        new CreateContentArticleCommand.LiteratureChapterCommand(101L, "第一章", "<p>旧第一章</p>"),
                        new CreateContentArticleCommand.LiteratureChapterCommand(102L, "第二章", "<p>旧第二章</p>")
                )),
                null
        );
        when(revisions.find(11L)).thenReturn(Optional.of(new ArticleRevisionPort.StoredRevision(
                ArticleRevisionStatus.IN_REVIEW, storedCommand, null,
                Instant.parse("2026-12-01T00:00:00Z"), Instant.parse("2026-12-01T00:00:00Z")
        )));
        when(sanitizer.embeddedImages("<p>旧导读</p>")).thenReturn(
                new RichTextSanitizerPort.EmbeddedImages(1, List.of(50L)));
        when(sanitizer.embeddedImages("<p>旧第一章</p>")).thenReturn(
                new RichTextSanitizerPort.EmbeddedImages(1, List.of(80L)));
        when(sanitizer.embeddedImages("<p>旧第二章</p>")).thenReturn(RichTextSanitizerPort.EmbeddedImages.NONE);
        when(sanitizer.sanitize("<p>新导读</p>")).thenReturn("<p>新导读</p>");
        when(sanitizer.embeddedImages("<p>新导读</p>")).thenReturn(
                new RichTextSanitizerPort.EmbeddedImages(2, List.of(50L, 51L)));
        when(sanitizer.sanitizeBody("<p>新第一章</p>")).thenReturn(new RichTextSanitizerPort.SanitizedBody(
                "<p>新第一章</p>", "新第一章", new RichTextSanitizerPort.EmbeddedImages(2, List.of(80L, 81L))));
        when(sanitizer.sanitizeBody("<p>新第二章</p>")).thenReturn(new RichTextSanitizerPort.SanitizedBody(
                "<p>新第二章</p>", "新第二章", new RichTextSanitizerPort.EmbeddedImages(1, List.of(82L))));
        when(revisions.updateInReview(eq(11L), eq(4L), any())).thenReturn(OptionalLong.of(5L));

        // 20L (cover), 50L (body), 80L (chapter) are already in storedRevisionAssets; only 51L, 81L, 82L should be queried
        Set<Long> newCandidates = Set.of(51L, 81L, 82L);
        when(content.findUsableReviewImageIds(11L, newCandidates, 7L)).thenReturn(newCandidates);

        ManageContentUseCase.ReviewRevision pendingEdit = new ManageContentUseCase.ReviewRevision(
                "新修订标题", "新修订简介", "<p>新导读</p>", 20L, ContentRating.TEEN, ArticleVisibility.PUBLIC,
                List.of(), null,
                List.of(
                        new ManageContentUseCase.ChapterRevision(101L, "第一章", "<p>新第一章</p>"),
                        new ManageContentUseCase.ChapterRevision(102L, "第二章", "<p>新第二章</p>")
                ),
                List.of(), List.of(),
                null, null, null, null, null, null, null, null, null,
                "修订待审稿插图", 4L
        );

        assertEquals(5L, service.revise(11L, pendingEdit, 7L));
        verify(content, times(1)).findUsableReviewImageIds(11L, newCandidates, 7L);
        verify(content, never()).isUsableReviewImage(anyLong(), anyLong(), anyLong());

        // Reject when 82L is unauthorized / not ready
        when(content.findUsableReviewImageIds(11L, newCandidates, 7L)).thenReturn(Set.of(51L, 81L));
        BusinessException rejected = assertThrows(BusinessException.class,
                () -> service.revise(11L, pendingEdit, 7L));
        assertTrue(rejected.getMessage().contains("章节插图"));
        verify(revisions, times(1)).updateInReview(eq(11L), eq(4L), any());
    }

    @Test
    void rejectsGameMetadataOnNonGameAndAppliesItOnGameWork() {
        reviewTarget(2L);
        ManageContentUseCase.GameMetadataRevision metadata = new ManageContentUseCase.GameMetadataRevision(
                " 溯光工作室 ", " Godot 4.3 ", LocalDate.of(2026, 9, 1)
        );
        ManageContentUseCase.ReviewRevision invalid = new ManageContentUseCase.ReviewRevision(
                "小说", "简介", "<p>body</p>", null, List.of(),
                List.of(), metadata, "补充引擎信息", 2L
        );
        assertThrows(BusinessException.class, () -> service.revise(11L, invalid, 7L));

        when(content.findReviewTarget(21L)).thenReturn(Optional.of(new ContentAdministrationPort.ReviewTarget(
                21L, 9L, ArticleType.GAME, ArticleStatus.IN_REVIEW, 2L, "独立游戏", null
        )));
        when(sanitizer.sanitize("<p>body</p>")).thenReturn("<p>body</p>");
        when(content.updateReviewRevision(21L, "独立游戏", "简介", "<p>body</p>", null, null, 2L)).thenReturn(1);
        ManageContentUseCase.ReviewRevision valid = new ManageContentUseCase.ReviewRevision(
                "独立游戏", "简介", "<p>body</p>", null, List.of(),
                List.of(), metadata, "补充开发团队与引擎", 2L
        );

        assertEquals(3L, service.revise(21L, valid, 7L));
        verify(content).updateReviewGameMetadata(21L, "溯光工作室", "Godot 4.3", LocalDate.of(2026, 9, 1));
    }

    @Test
    void revisesTaxonomyVisibilityAndDownloads() {
        TaxonomyCatalogPort taxonomyCatalog = mock(TaxonomyCatalogPort.class);
        ContentAdministrationService fullService = new ContentAdministrationService(
                content, revisions, revisionApplier, sanitizer, notifications, taxonomyCatalog
        );
        when(content.findReviewTarget(31L)).thenReturn(Optional.of(new ContentAdministrationPort.ReviewTarget(
                31L, 9L, ArticleType.GAME, ArticleStatus.PUBLISHED, 4L, "游戏资源", null
        )));
        when(taxonomyCatalog.findCatalog(ArticleType.GAME, true)).thenReturn(new ContentTaxonomyView.Catalog(List.of(
                new ContentTaxonomyView.Term(17L, ArticleType.GAME, "rpg", "角色扮演", "RPG", null, null, true, 0)
        )));
        when(content.isUsableReviewDownloadAsset(31L, 42L, 7L)).thenReturn(true);
        when(content.isUsableReviewDownloadAsset(31L, 99L, 7L)).thenReturn(true);
        when(sanitizer.sanitize("<p>body</p>")).thenReturn("<p>body</p>");
        when(content.updateReviewRevision(31L, "游戏资源", "简介", "<p>body</p>", null, ContentRating.TEEN, 4L)).thenReturn(1);

        ManageContentUseCase.ReviewRevision revision = new ManageContentUseCase.ReviewRevision(
                "游戏资源", "简介", "<p>body</p>", null, ContentRating.TEEN, ArticleVisibility.MEMBERS_ONLY,
                List.of("RPG"), List.of(17L),
                List.of(), List.of(), List.of(),
                null, null, null, null, null, null, null, null,
                new ContentDownloadSettings(List.of(
                        new ContentDownloadSettings.Resource(42L, DownloadPolicy.SIGNIN),
                        new ContentDownloadSettings.Resource(99L, DownloadPolicy.REPLY)
                ), DownloadPolicy.ALLOW),
                "同步调整下载权限与分类", 4L
        );

        assertEquals(5L, fullService.revise(31L, revision, 7L));
        verify(content).updateReviewVisibility(31L, ArticleVisibility.MEMBERS_ONLY);
        verify(content).replaceReviewTaxonomy(31L, ArticleType.GAME, List.of(
                new ContentArticleWriteModel.TaxonomyAssignment(17L, 0)
        ));
        verify(content).updateReviewDownloads(31L, new ContentDownloadSettings(List.of(
                new ContentDownloadSettings.Resource(42L, DownloadPolicy.SIGNIN),
                new ContentDownloadSettings.Resource(99L, DownloadPolicy.REPLY)
        ), DownloadPolicy.ALLOW));
    }

    @Test
    void revisesMusicMetadataAndGalleryLayoutOnlyForMatchingArticleTypes() {
        when(content.findReviewTarget(41L)).thenReturn(Optional.of(new ContentAdministrationPort.ReviewTarget(
                41L, 9L, ArticleType.MUSIC, ArticleStatus.IN_REVIEW, 1L, "新曲", null
        )));
        when(sanitizer.sanitize("<p>body</p>")).thenReturn("<p>body</p>");
        when(content.updateReviewRevision(41L, "新曲", "简介", "<p>body</p>", null, null, 1L)).thenReturn(1);

        ManageContentUseCase.ReviewRevision wrongGallery = new ManageContentUseCase.ReviewRevision(
                "新曲", "简介", "<p>body</p>", null, null, null, List.of(), null,
                List.of(), List.of(), List.of(), null, null, null, null, null,
                null, null, "GRID", null, "错用图集布局", 1L
        );
        assertThrows(BusinessException.class, () -> service.revise(41L, wrongGallery, 7L));

        ManageContentUseCase.ReviewRevision validMusic = new ManageContentUseCase.ReviewRevision(
                "新曲", "简介", "<p>body</p>", null, null, null, List.of(), null,
                List.of(), List.of(), List.of(), null, null, null, null, null,
                null,
                new ManageContentUseCase.MusicMetadataRevision(" 星尘专辑 ", " 溯光 ", LocalDate.of(2026, 7, 1)),
                null, null, "补充专辑信息", 1L
        );
        assertEquals(2L, service.revise(41L, validMusic, 7L));
        verify(content).updateReviewMusicMetadata(41L, "星尘专辑", "溯光", LocalDate.of(2026, 7, 1));

        when(content.findReviewTarget(42L)).thenReturn(Optional.of(new ContentAdministrationPort.ReviewTarget(
                42L, 9L, ArticleType.GALLERY, ArticleStatus.IN_REVIEW, 1L, "画集", null
        )));
        when(content.updateReviewRevision(42L, "画集", "简介", "<p>body</p>", null, null, 1L)).thenReturn(1);
        ManageContentUseCase.ReviewRevision validGallery = new ManageContentUseCase.ReviewRevision(
                "画集", "简介", "<p>body</p>", null, null, null, List.of(), null,
                List.of(), List.of(), List.of(), null, null, null, null, null,
                null, null, "SLIDESHOW", null, "改为幻灯片布局", 1L
        );
        assertEquals(2L, service.revise(42L, validGallery, 7L));
        verify(content).updateReviewGalleryLayout(42L, GalleryLayout.SLIDESHOW);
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

    private static MediaAsset readyAsset(long id, long ownerId, MediaKind kind, Long durationMs) {
        Instant now = Instant.parse("2026-12-01T00:00:00Z");
        return new MediaAsset(
                id, ownerId, "key-" + id, "bucket", "local", "LOCAL", "file-" + id,
                kind, "application/octet-stream", 1024L, null, null, null, durationMs,
                MediaAssetStatus.READY, Map.of(), now, now, 0L
        );
    }

    private ManageContentUseCase.ReviewRevision revision(long version, Long coverAssetId, String note) {
        return new ManageContentUseCase.ReviewRevision("title", "summary",
                "<script>x</script><p>body</p>", coverAssetId,
                List.of(), note, version);
    }
}
