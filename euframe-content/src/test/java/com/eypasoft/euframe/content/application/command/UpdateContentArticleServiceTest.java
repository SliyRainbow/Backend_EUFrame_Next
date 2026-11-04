package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.content.application.port.out.ArticleRevisionPort;
import com.eypasoft.euframe.content.application.port.out.CreateContentArticlePort;
import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.content.application.port.out.TaxonomyCatalogPort;
import com.eypasoft.euframe.content.application.port.out.UpdateContentArticlePort;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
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
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import com.eypasoft.euframe.content.domain.model.ArticleRevisionStatus;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ArticleVisibility;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.content.domain.model.MediaAssetStatus;
import com.eypasoft.euframe.content.domain.model.MediaKind;

class UpdateContentArticleServiceTest {

    private static final Instant NOW = Instant.parse("2026-07-19T00:00:00Z");

    private UpdateContentArticlePort updates;
    private ArticleRevisionPort revisions;
    private RuntimeSettingsProvider settings;
    private UpdateContentArticleService service;

    @BeforeEach
    void setUp() {
        updates = mock(UpdateContentArticlePort.class);
        revisions = mock(ArticleRevisionPort.class);
        settings = mock(RuntimeSettingsProvider.class);
        when(settings.requireReviewBeforePublish()).thenReturn(true);
        MediaAssetReader assets = mock(MediaAssetReader.class);
        when(assets.findAllById(any())).thenReturn(Map.of(101L, asset()));
        CreateContentArticleService preparer = new CreateContentArticleService(
                assets, mock(CreateContentArticlePort.class), mock(TaxonomyCatalogPort.class), new StubRichTextSanitizer(), settings,
                new ObjectMapper(), Clock.fixed(NOW, ZoneOffset.UTC)
        );
        service = new UpdateContentArticleService(updates, revisions, preparer, settings, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void anUnpublishedWorkIsEditedInPlaceAndKeepsItsChildIdentities() {
        state(ArticleType.VIDEO, ArticleStatus.DRAFT, 3, Set.of(), false);
        when(updates.update(eq(7L), eq(9L), eq(3L), any())).thenAnswer(invocation -> {
            ContentArticleWriteModel model = invocation.getArgument(3);
            assertEquals(ArticleStatus.IN_REVIEW, model.status());
            assertEquals(77L, ((ContentArticleWriteModel.VideoWriteModel) model.content()).episodes().getFirst().episodeId());
            return 4L;
        });

        assertEquals(4, service.update(7, 9, 3, videoCommand(ArticleStatus.PUBLISHED)).version());
        verifyNoInteractions(revisions);
    }

    /** 审核中的作品保存草稿就撤回了审核 */
    @Test
    void savingADraftOfAWorkInReviewWithdrawsIt() {
        state(ArticleType.VIDEO, ArticleStatus.IN_REVIEW, 3, Set.of(), false);
        when(updates.update(eq(7L), eq(9L), eq(3L), argThat(model -> model.status() == ArticleStatus.DRAFT))).thenReturn(4L);

        assertEquals(4, service.update(7, 9, 3, videoCommand(ArticleStatus.DRAFT)).version());
    }

    /** 已发布的作品读者正在看：保存、提交都进修订稿，作品本身一行不动 */
    @Test
    void editsToAPublishedWorkGoIntoItsRevision() {
        state(ArticleType.VIDEO, ArticleStatus.PUBLISHED, 3, Set.of(), false);
        when(revisions.save(eq(7L), eq(9L), eq(3L), any(), any())).thenReturn(OptionalLong.of(4));

        assertEquals(4, service.update(7, 9, 3, videoCommand(ArticleStatus.DRAFT)).version());
        assertEquals(4, service.update(7, 9, 3, videoCommand(ArticleStatus.PUBLISHED)).version());

        ArgumentCaptor<CreateContentArticleCommand> stored = ArgumentCaptor.forClass(CreateContentArticleCommand.class);
        verify(revisions).save(eq(7L), eq(9L), eq(3L), stored.capture(), eq(ArticleRevisionStatus.DRAFT));
        verify(revisions).save(eq(7L), eq(9L), eq(3L), any(), eq(ArticleRevisionStatus.IN_REVIEW));
        verify(updates, never()).update(anyLong(), anyLong(), anyLong(), any());
        // 存进修订稿的是净化后的正文、规范化后的标题，不存状态
        assertEquals("<p>Body</p>", stored.getValue().bodyHtml());
        assertEquals("Updated", stored.getValue().title());
        assertNull(stored.getValue().status());
    }

    /** 站点关闭了发布前审核：提交已发布作品的修改直接替换线上内容，修订稿随之删除 */
    @Test
    void withoutReviewASubmittedEditReplacesTheOnlineVersionDirectly() {
        when(settings.requireReviewBeforePublish()).thenReturn(false);
        state(ArticleType.VIDEO, ArticleStatus.PUBLISHED, 3, Set.of(), true);
        when(revisions.find(7)).thenReturn(Optional.of(stored(videoCommand(ArticleStatus.DRAFT))));
        when(updates.update(eq(7L), eq(9L), eq(3L), argThat(model ->
                model.status() == ArticleStatus.PUBLISHED && NOW.minusSeconds(3600).equals(model.publishedAt())))).thenReturn(4L);

        assertEquals(4, service.update(7, 9, 3, videoCommand(ArticleStatus.PUBLISHED)).version());
        verify(revisions).delete(7);
    }

    /**
     * 编辑器按需加载章节正文，没打开过的章节不回传：修订稿里改过的那一章沿用修订稿的正文，
     * 修订稿里也没改过的继续沿用线上正文。
     */
    @Test
    void chaptersTheAuthorDidNotOpenKeepTheirRevisionBodies() {
        state(ArticleType.LITERATURE, ArticleStatus.PUBLISHED, 3, Set.of(), true);
        when(revisions.find(7)).thenReturn(Optional.of(stored(novel(ArticleStatus.DRAFT,
                chapter(1L, "第一章", "<p>修订稿里改过</p>"), chapter(2L, "第二章", null)))));
        when(revisions.save(eq(7L), eq(9L), eq(3L), any(), any())).thenReturn(OptionalLong.of(4));

        service.update(7, 9, 3, novel(ArticleStatus.PUBLISHED,
                chapter(1L, "第一章", null), chapter(2L, "第二章", null), chapter(null, "第三章", "<p>新写的</p>")));

        ArgumentCaptor<CreateContentArticleCommand> stored = ArgumentCaptor.forClass(CreateContentArticleCommand.class);
        verify(revisions).save(eq(7L), eq(9L), eq(3L), stored.capture(), eq(ArticleRevisionStatus.IN_REVIEW));
        List<CreateContentArticleCommand.LiteratureChapterCommand> chapters =
                ((CreateContentArticleCommand.LiteratureCommand) stored.getValue().content()).chapters();
        assertEquals("<p>修订稿里改过</p>", chapters.get(0).bodyHtml());
        assertNull(chapters.get(1).bodyHtml());
        assertEquals("<p>新写的</p>", chapters.get(2).bodyHtml());
    }

    /** 沿用正文的章节提交时也要有内容：正文为空的已有章节由持久化端口查出 */
    @Test
    void submittingNeedsEveryChapterToHaveABody() {
        state(ArticleType.LITERATURE, ArticleStatus.DRAFT, 3, Set.of(2L), false);

        BusinessException blank = assertThrows(BusinessException.class, () -> service.update(7, 9, 3,
                novel(ArticleStatus.PUBLISHED, chapter(1L, "第一章", null), chapter(2L, "空着的一章", null))));

        assertTrue(blank.getMessage().contains("空着的一章"));
        when(updates.update(eq(7L), eq(9L), eq(3L), any())).thenReturn(4L);
        service.update(7, 9, 3, novel(ArticleStatus.DRAFT, chapter(1L, "第一章", null), chapter(2L, "空着的一章", null)));
    }

    /** 被下架退回的作品还留着修订稿：保存时把它并回作品本身 */
    @Test
    void aTakenDownWorkFoldsItsLeftoverRevisionBackIntoItself() {
        state(ArticleType.LITERATURE, ArticleStatus.REJECTED, 3, Set.of(), true);
        when(revisions.find(7)).thenReturn(Optional.of(stored(novel(ArticleStatus.DRAFT, chapter(1L, "第一章", "<p>修订稿的版本</p>")))));
        when(updates.update(eq(7L), eq(9L), eq(3L), argThat(model -> {
            var literature = (ContentArticleWriteModel.LiteratureWriteModel) model.content();
            return model.status() == ArticleStatus.IN_REVIEW
                    && literature.chapters().getFirst().text().sanitizedBodyHtml().equals("<p>修订稿的版本</p>");
        }))).thenReturn(4L);

        assertEquals(4, service.update(7, 9, 3, novel(ArticleStatus.PUBLISHED, chapter(1L, "第一章", null))).version());
        verify(revisions).delete(7);
    }

    @Test
    void staleVersionsAndOtherAuthorsAreRefusedBeforeWriting() {
        state(ArticleType.VIDEO, ArticleStatus.DRAFT, 4, Set.of(), false);

        assertEquals(409, assertThrows(BusinessException.class, () -> service.update(7, 9, 3, videoCommand(ArticleStatus.DRAFT))).getCode());
        assertEquals(403, assertThrows(BusinessException.class, () -> service.update(7, 10, 4, videoCommand(ArticleStatus.DRAFT))).getCode());
        verify(updates, never()).update(anyLong(), anyLong(), anyLong(), any());
    }

    /** 作者只能保存或提交，审核结论由审核员给出 */
    @Test
    void authorsCannotSetReviewOutcomesThemselves() {
        state(ArticleType.VIDEO, ArticleStatus.DRAFT, 3, Set.of(), false);

        assertThrows(BusinessException.class, () -> service.update(7, 9, 3, videoCommand(ArticleStatus.ARCHIVED)));
        assertThrows(BusinessException.class, () -> service.update(7, 9, 3, videoCommand(ArticleStatus.REJECTED)));
    }

    @Test
    void discardingARevisionNeedsTheCurrentVersion() {
        state(ArticleType.VIDEO, ArticleStatus.PUBLISHED, 3, Set.of(), true);
        when(revisions.discard(7, 9, 3)).thenReturn(OptionalLong.of(4));

        assertEquals(4, service.discardRevision(7, 9, 3));
        assertEquals(409, assertThrows(BusinessException.class, () -> service.discardRevision(7, 9, 2)).getCode());
    }

    private void state(ArticleType type, ArticleStatus status, long version, Set<Long> blankChapters, boolean hasRevision) {
        when(updates.findState(7)).thenReturn(Optional.of(new UpdateContentArticlePort.ArticleEditState(
                7, 9, type, status, status == ArticleStatus.DRAFT || status == ArticleStatus.IN_REVIEW ? null : NOW.minusSeconds(3600),
                version, blankChapters, hasRevision
        )));
    }

    private static ArticleRevisionPort.StoredRevision stored(CreateContentArticleCommand content) {
        return new ArticleRevisionPort.StoredRevision(ArticleRevisionStatus.DRAFT, content, null, null, NOW);
    }

    private CreateContentArticleCommand novel(ArticleStatus status, CreateContentArticleCommand.LiteratureChapterCommand... chapters) {
        return new CreateContentArticleCommand(
                ArticleType.LITERATURE, status, ArticleVisibility.PUBLIC, null, "小说", "简介", "<p>作品介绍</p>", null,
                ContentRating.GENERAL, List.of(), List.of(), new CreateContentArticleCommand.LiteratureCommand(List.of(chapters))
        );
    }

    private static CreateContentArticleCommand.LiteratureChapterCommand chapter(Long id, String title, String bodyHtml) {
        return new CreateContentArticleCommand.LiteratureChapterCommand(id, title, bodyHtml);
    }

    private CreateContentArticleCommand videoCommand(ArticleStatus status) {
        return new CreateContentArticleCommand(
                ArticleType.VIDEO, status, ArticleVisibility.PUBLIC, "updated-video",
                " Updated ", "Summary", "<p>Body</p><script>x</script>", null, ContentRating.GENERAL, List.of("tag"), List.of(),
                new CreateContentArticleCommand.VideoCommand(List.of(
                        new CreateContentArticleCommand.VideoEpisodeCommand(77L, "Episode", 0, 101, null, false, List.of())
                ))
        );
    }

    private MediaAsset asset() {
        return new MediaAsset(
                101, 9, "LOCAL", "", "content/9/video.mp4", null, "video.mp4", MediaKind.VIDEO,
                "video/mp4", 100, "a".repeat(64), null, null, 1_000L, MediaAssetStatus.READY,
                Map.of(), NOW, NOW, 0
        );
    }
}
