package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.api.query.ContentArticleDetailView;

import com.eypasoft.euframe.content.api.query.ContentAdministrationView;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.command.CreateContentArticleCommand;
import com.eypasoft.euframe.content.application.port.out.ArticleRevisionPort;
import com.eypasoft.euframe.content.application.port.out.ArticleTaxonomyReader;
import com.eypasoft.euframe.content.application.port.out.ContentAdministrationPort;
import com.eypasoft.euframe.content.application.port.out.ContentArticleReader;
import com.eypasoft.euframe.content.application.port.out.LiteratureChapterReader;
import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.application.port.out.OwnedMediaAssetReader;
import com.eypasoft.euframe.content.application.port.out.PreviewMediaDelivery;
import com.eypasoft.euframe.content.application.port.out.RichTextSanitizerPort;
import com.eypasoft.euframe.content.application.port.out.TaxonomyCatalogPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.eypasoft.euframe.content.domain.model.ArticleContent;
import com.eypasoft.euframe.content.api.model.ArticleRevisionStatus;
import com.eypasoft.euframe.content.domain.model.ArticleStatistics;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ArticleVisibility;
import com.eypasoft.euframe.content.domain.model.ContentArticle;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.api.model.GameArchitecture;
import com.eypasoft.euframe.content.domain.model.GameContent;
import com.eypasoft.euframe.content.api.model.GamePlatform;
import com.eypasoft.euframe.content.domain.model.LiteratureContent;
import com.eypasoft.euframe.content.api.model.MediaAssetStatus;
import com.eypasoft.euframe.content.api.model.MediaKind;
import com.eypasoft.euframe.content.domain.model.VideoContent;

/** 审核台：审的是哪一份（作品本身或修订稿）、给审核员的提示按那一份算，内容与读者看到的详情同一结构。 */
class ContentReviewQueryServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-27T00:00:00Z");

    private final ContentAdministrationPort content = mock(ContentAdministrationPort.class);
    private final ContentArticleReader articles = mock(ContentArticleReader.class);
    private final ArticleRevisionPort revisions = mock(ArticleRevisionPort.class);
    private final MediaAssetReader assets = mock(MediaAssetReader.class);
    private final LiteratureChapterReader chapters = mock(LiteratureChapterReader.class);
    private final OwnedMediaAssetReader mediaCatalog = mock(OwnedMediaAssetReader.class);
    private ContentReviewQueryService service;

    @BeforeEach
    void setUp() {
        MediaDeliveryPort delivery = PreviewMediaDelivery.of(asset ->
                new MediaDeliveryPort.AccessGrant("/media/" + asset.id(), NOW.plusSeconds(60)));
        when(assets.findAllById(any())).thenReturn(Map.of());
        service = new ContentReviewQueryService(content, articles, revisions,
                new ArticleDetailViewAssembler(assets, delivery, mock(ArticleTaxonomyReader.class), Optional.empty()),
                new ArticleRevisionViewAssembler(assets, delivery, mock(TaxonomyCatalogPort.class), mock(RichTextSanitizerPort.class)),
                chapters, mediaCatalog);
    }

    @Test
    void aSubmissionIsReviewedAsItStandsWithHintsForWhatIsMissing() {
        stored(ArticleStatus.IN_REVIEW, new VideoContent(List.of()), " ");

        var detail = service.detail(5).orElseThrow();

        assertEquals(ContentAdministrationView.ReviewSubject.SUBMISSION, detail.pending());
        assertNull(detail.proposed());
        assertEquals(List.of("MISSING_REQUIRED_MEDIA", "EMPTY_SUMMARY"), detail.riskFlags());
    }

    /** 修订稿送审：审核员审的是改后的样子，提示也按修订稿算——线上版本有章节，修订稿把章节全删了也要提示 */
    @Test
    void aSubmittedRevisionIsReviewedFromItsProposedContent() {
        stored(ArticleStatus.PUBLISHED, new LiteratureContent(10, 1, List.of(new LiteratureContent.Chapter(1, 0, "第一章", 10, NOW))),
                "简介");
        when(revisions.find(5)).thenReturn(Optional.of(new ArticleRevisionPort.StoredRevision(
                ArticleRevisionStatus.IN_REVIEW, novel("改后的标题"), null, NOW, NOW)));

        var detail = service.detail(5).orElseThrow();

        assertEquals(ContentAdministrationView.ReviewSubject.REVISION, detail.pending());
        assertEquals("线上标题", detail.current().title());
        assertEquals("改后的标题", detail.proposed().title());
        assertEquals(ArticleRevisionStatus.IN_REVIEW, detail.revision().status());
        assertEquals(List.of("NO_CHAPTER"), detail.riskFlags());
    }

    /** 修订稿还是草稿：没有待审的内容，审核员仍能看到它，按作品当前的内容给提示 */
    @Test
    void aDraftRevisionIsVisibleButNotPending() {
        stored(ArticleStatus.PUBLISHED, new LiteratureContent(10, 1, List.of(new LiteratureContent.Chapter(1, 0, "第一章", 10, NOW))),
                "简介");
        when(revisions.find(5)).thenReturn(Optional.of(new ArticleRevisionPort.StoredRevision(
                ArticleRevisionStatus.DRAFT, novel("改后的标题"), null, null, NOW)));

        var detail = service.detail(5).orElseThrow();

        assertNull(detail.pending());
        assertEquals("改后的标题", detail.proposed().title());
        assertEquals(List.of(), detail.riskFlags());
    }

    @Test
    void aGameNeedsEitherAFileOrADownloadLink() {
        stored(ArticleStatus.IN_REVIEW, new GameContent(null, null, null, List.of(new GameContent.GameRelease(
                1, "1.0", null, null, 0, List.of(), List.of(new GameContent.GameDownloadLink(
                        2, "网盘", "https://pan.baidu.com/s/1", null, GamePlatform.OTHER, 0))))), "简介");

        assertEquals(List.of(), service.detail(5).orElseThrow().riskFlags());
    }

    /** 送审后文件被隔离了：审核台照样打开，取不到的文件只剩 id（游戏资源包也照样列出），并提示文件不可用 */
    @Test
    void aSubmissionWhoseFilesAreNoLongerAvailableStillOpens() {
        stored(ArticleStatus.IN_REVIEW, new VideoContent(List.of(new VideoContent.VideoEpisode(
                1, "第一集", 0, 70, null, null, List.of()))), "简介");

        var detail = service.detail(5).orElseThrow();

        var episode = ((ContentArticleDetailView.VideoContentView) detail.current().content()).episodes().getFirst();
        assertEquals("70", episode.source().id());
        assertNull(episode.source().url());
        assertEquals(List.of("MEDIA_NOT_READY"), detail.riskFlags());

        stored(ArticleStatus.IN_REVIEW, new GameContent(null, null, null, List.of(new GameContent.GameRelease(
                1, "1.0", null, null, 0, List.of(new GameContent.GamePackage(
                        2, 80, "本体", GamePlatform.WINDOWS, GameArchitecture.X64, 0)), List.of()))), "简介");

        var game = (ContentArticleDetailView.GameContentView) service.detail(5).orElseThrow().current().content();
        var file = game.releases().getFirst().packages().getFirst();
        assertEquals("80", file.source().id());
        assertNull(file.source().url());
    }

    @Test
    void theReviewDeskLoadsAnyChapterOfAWorkThatStillExists() {
        when(chapters.findBody(5, 50)).thenReturn(Optional.of(new LiteratureChapterReader.ChapterBodyRow(
                new LiteratureChapterView.ChapterBody("50", "第一章", "<p>正文</p>", 2), 9)));

        var chapter = service.chapter(5, 50).orElseThrow();
        assertEquals(50L, chapter.id());
        assertEquals("<p>正文</p>", chapter.bodyHtml());
        assertTrue(service.chapter(5, 51).isEmpty());
    }

    @Test
    void loadsMultipleChaptersInBatchWithDeduplication() {
        when(chapters.findBodies(5L, List.of(50L, 51L))).thenReturn(List.of(
                new LiteratureChapterView.ChapterBody("50", "第一章", "<p>一</p>", 1),
                new LiteratureChapterView.ChapterBody("51", "第二章", "<p>二</p>", 1)
        ));

        var loaded = service.chapters(5L, List.of(50L, 51L, 50L, 0L));

        assertEquals(2, loaded.size());
        assertEquals(50L, loaded.get(0).id());
        assertEquals("<p>二</p>", loaded.get(1).bodyHtml());
        assertEquals(List.of(), service.chapters(0L, List.of(50L)));
    }

    @Test
    void reviewMediaLibraryEnforcesRevisableStatusAndSeparatesAuthorWorkScopeFromReviewerSelfScope() {
        when(content.findReviewTarget(5L)).thenReturn(Optional.of(new ContentAdministrationPort.ReviewTarget(
                5L, 9L, ArticleType.VIDEO, ArticleStatus.PUBLISHED, 3L, "线上视频", null)));
        when(content.findReviewTarget(6L)).thenReturn(Optional.of(new ContentAdministrationPort.ReviewTarget(
                6L, 9L, ArticleType.VIDEO, ArticleStatus.DRAFT, 1L, "私人草稿", null)));
        when(mediaCatalog.findOwned(any())).thenReturn(List.of(
                new OwnedMediaAssetReader.SummaryRow(
                        701L, "ep01.zh-CN.ass", MediaKind.SUBTITLE, "text/x-ssa",
                        2048L, null, null, null, MediaAssetStatus.READY, NOW, true, true)
        ));

        BusinessException draftBlocked = assertThrows(BusinessException.class, () -> service.mediaLibrary(
                6L, 88L, ContentAdministrationView.ReviewMediaScope.AUTHOR, List.of(MediaKind.SUBTITLE), null, null, 30));
        assertEquals(409, draftBlocked.getStatus());

        var authorPage = service.mediaLibrary(
                5L, 88L, ContentAdministrationView.ReviewMediaScope.AUTHOR,
                List.of(MediaKind.SUBTITLE), "ep01", null, 30).orElseThrow();
        assertEquals(1, authorPage.items().size());
        assertEquals(701L, authorPage.items().getFirst().id());
        assertTrue(authorPage.items().getFirst().usedInArticle());
        verify(mediaCatalog).findOwned(new OwnedMediaAssetReader.Query(
                9L, List.of(MediaKind.SUBTITLE), MediaAssetStatus.READY, "ep01", 5L, true, null, 31));

        service.mediaLibrary(
                5L, 88L, ContentAdministrationView.ReviewMediaScope.SELF,
                List.of(MediaKind.IMAGE, MediaKind.VIDEO), null, null, 20).orElseThrow();
        verify(mediaCatalog).findOwned(new OwnedMediaAssetReader.Query(
                88L, List.of(MediaKind.IMAGE, MediaKind.VIDEO), MediaAssetStatus.READY, "", 5L, false, null, 21));
    }

    private void stored(ArticleStatus status, ArticleContent typed, String summary) {
        ArticleType type = typed.type();
        when(content.findReviewRecord(5)).thenReturn(Optional.of(new ContentAdministrationPort.ReviewRecord(
                5, type, status, 3, NOW, NOW, status == ArticleStatus.PUBLISHED ? NOW : null, null,
                new ContentAdministrationView.ReviewAuthor(9, "author", "作者", 1, 0), List.of(), List.of())));
        when(articles.findById(5)).thenReturn(Optional.of(new ContentArticle(
                5, 9, type, status, ArticleVisibility.PUBLIC, "线上标题", summary, "<p>介绍</p>", null,
                ContentRating.GENERAL, status == ArticleStatus.PUBLISHED ? NOW : null, NOW, NOW, 3, List.of(),
                new ArticleStatistics(0, 0, 0, 0), typed, null)));
    }

    private static CreateContentArticleCommand novel(String title) {
        return new CreateContentArticleCommand(
                ArticleType.LITERATURE, null, ArticleVisibility.PUBLIC, title, "简介", "<p>介绍</p>", null,
                ContentRating.GENERAL, List.of(), List.of(), new CreateContentArticleCommand.LiteratureCommand(List.of())
        );
    }
}
