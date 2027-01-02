package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.api.query.ContentArticleDetailView;

import com.eypasoft.euframe.content.ContentPolicyTestFixture;

import com.eypasoft.euframe.content.adapter.out.sanitization.JsoupContentBodyPolicy;
import com.eypasoft.euframe.content.application.command.CreateContentArticleCommand;
import com.eypasoft.euframe.content.application.port.out.ArticleParticipationPort;
import com.eypasoft.euframe.content.application.port.out.ArticleRevisionPort;
import com.eypasoft.euframe.content.application.port.out.ArticleTaxonomyReader;
import com.eypasoft.euframe.content.application.port.out.ContentArticleReader;
import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.application.port.out.PreviewMediaDelivery;
import com.eypasoft.euframe.content.application.port.out.RichTextSanitizerPort;
import com.eypasoft.euframe.content.application.port.out.TaxonomyCatalogPort;
import com.eypasoft.euframe.content.application.port.out.ViewerAccessPassPort;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.eypasoft.euframe.content.api.model.ArticleRevisionStatus;
import com.eypasoft.euframe.content.domain.model.ArticleStatistics;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ArticleVisibility;
import com.eypasoft.euframe.content.domain.model.ContentArticle;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.api.model.DownloadPolicy;
import com.eypasoft.euframe.content.api.model.GameArchitecture;
import com.eypasoft.euframe.content.domain.model.GameContent;
import com.eypasoft.euframe.content.api.model.GamePlatform;
import com.eypasoft.euframe.content.domain.model.LiteratureContent;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.content.api.model.MediaAssetStatus;
import com.eypasoft.euframe.content.api.model.MediaKind;
import com.eypasoft.euframe.content.api.model.SubtitleFormat;
import com.eypasoft.euframe.content.domain.model.VideoContent;

class ContentArticleDetailQueryServiceTest {

    private final ContentArticleReader articleReader = mock(ContentArticleReader.class);
    private final MediaAssetReader assetReader = mock(MediaAssetReader.class);
    private final MediaDeliveryPort deliveryPort = PreviewMediaDelivery.of(asset ->
            new MediaDeliveryPort.AccessGrant(
                    "https://cdn.example/" + asset.storageKey(), Instant.parse("2026-07-19T01:00:00Z")));
    private final ArticleTaxonomyReader taxonomyReader = mock(ArticleTaxonomyReader.class);
    private final ArticleRevisionPort revisions = mock(ArticleRevisionPort.class);
    private final TaxonomyCatalogPort taxonomyCatalog = mock(TaxonomyCatalogPort.class);
    private final RichTextSanitizerPort sanitizer = mock(RichTextSanitizerPort.class);
    private final ContentArticleDetailQueryService service = new ContentArticleDetailQueryService(
            articleReader, new ArticleDetailViewAssembler(assetReader, deliveryPort, taxonomyReader, Optional.empty()),
            revisions,
                new ArticleRevisionViewAssembler(assetReader, deliveryPort, taxonomyCatalog, sanitizer),
                new CachedContentArticleDetails(articleReader,
                new ArticleDetailViewAssembler(assetReader, deliveryPort, taxonomyReader, Optional.empty())),
                new ContentBodyAccessService(new JsoupContentBodyPolicy(),
                        (article, user) -> false, user -> java.util.Optional.empty())
    ,
                ContentPolicyTestFixture.allowingReads());

    @Test
    void assemblesMultipleEpisodesWithTheirOwnSubtitlesUsingOneAssetBatch() {
        ContentArticle article = videoArticle(ArticleVisibility.PUBLIC);
        when(articleReader.findPublishedSnapshot(1)).thenReturn(Optional.of(article));
        when(assetReader.findAllById(any())).thenReturn(Map.of(
                101L, asset(101, MediaKind.VIDEO, "one.mp4"),
                102L, asset(102, MediaKind.SUBTITLE, "one.vtt"),
                103L, asset(103, MediaKind.VIDEO, "two.mp4")
        ));

        ContentArticleDetailView result = service.getPublicDetail(1).orElseThrow();
        ContentArticleDetailView.VideoContentView video = (ContentArticleDetailView.VideoContentView) result.content();

        assertEquals(2, video.episodes().size());
        assertEquals("102", video.episodes().getFirst().subtitles().getFirst().source().id());
        assertEquals("https://cdn.example/two.mp4", video.episodes().get(1).source().url());
        verify(assetReader).findAllById(any());
    }

    /**
     * 别人能不能打开由读取端口按统一的可见规则决定（私密、未发布、作者被封禁都读不到，见 ContentAuthorStandingIntegrationTest），
     * 公开详情不能退回到不看可见范围的 findById。
     */
    @Test
    void readsThePublicDetailOnlyThroughThePubliclyReadableQuery() {
        when(articleReader.findById(1)).thenReturn(Optional.of(videoArticle(ArticleVisibility.PRIVATE)));
        when(articleReader.findPublishedSnapshot(1)).thenReturn(Optional.empty());

        assertTrue(service.getPublicDetail(1).isEmpty());
        verify(articleReader, never()).findById(1);
    }

    @Test
    void letsTheAuthorLoadPrivateEditableDetailWithVersion() {
        when(articleReader.findById(1)).thenReturn(Optional.of(videoArticle(ArticleVisibility.PRIVATE)));
        when(assetReader.findAllById(any())).thenReturn(Map.of(
                101L, asset(101, MediaKind.VIDEO, "one.mp4"),
                102L, asset(102, MediaKind.SUBTITLE, "one.vtt"),
                103L, asset(103, MediaKind.VIDEO, "two.mp4")
        ));

        ContentArticleDetailView detail = service.getEditableDetail(1, 9).orElseThrow().article();

        assertEquals(0, detail.version());
        assertTrue(service.getEditableDetail(1, 10).isEmpty());
    }

    @Test
    void refusesToServePublishedContentWithMissingRequiredMedia() {
        when(articleReader.findPublishedSnapshot(1)).thenReturn(Optional.of(videoArticle(ArticleVisibility.PUBLIC)));
        when(assetReader.findAllById(any())).thenReturn(Map.of());

        assertThrows(IllegalStateException.class, () -> service.getPublicDetail(1));
    }

    /**
     * 媒体地址未必带原文件名（应用中转时是 /api/v1/media/{id}/content），游戏包要单独给出上传时的文件名；
     * 未就绪的文件跳过而不是让整页失败；网盘地址与提取码不进公开详情，只在作者编辑时带回。
     */
    @Test
    void listsGameFilesByTheirUploadNamesAndKeepsLinkSecretsForTheAuthor() {
        ContentArticle article = gameArticle();
        when(articleReader.findPublishedSnapshot(2)).thenReturn(Optional.of(article));
        when(articleReader.findById(2)).thenReturn(Optional.of(article));
        when(assetReader.findAllById(any())).thenReturn(Map.of(
                201L, archive(201, "objects/9f1c", "Game-Win64.zip", MediaAssetStatus.READY),
                202L, archive(202, "objects/77aa", "Game-Linux.zip", MediaAssetStatus.PROCESSING)
        ));

        ContentArticleDetailView.GameReleaseView release = firstRelease(service.getPublicDetail(2).orElseThrow());

        assertEquals(List.of("Game-Win64.zip"), release.packages().stream()
                .map(ContentArticleDetailView.GamePackageView::fileName).toList());
        assertEquals("https://cdn.example/objects/9f1c", release.packages().getFirst().source().url());
        ContentArticleDetailView.GameDownloadLinkView link = release.links().getFirst();
        assertEquals("pan.baidu.com", link.host());
        assertNull(link.url());
        assertNull(link.extractionCode());

        ContentArticleDetailView.GameDownloadLinkView editable =
                firstRelease(service.getEditableDetail(2, 9).orElseThrow().article()).links().getFirst();
        assertEquals("https://pan.baidu.com/s/1abc", editable.url());
        assertEquals("qwer", editable.extractionCode());
    }

    @Test
    void exposesReadyPromotionalImagesAndTrailersWithoutTreatingDownloadsOrMissingAssetsAsPreviews() {
        ContentArticle article = gameArticle(List.of(
                new GameContent.GameMedia(301, 0, "Screenshot"),
                new GameContent.GameMedia(302, 1, "Trailer"),
                new GameContent.GameMedia(303, 2, "Unavailable"),
                new GameContent.GameMedia(304, 3, "Not visual media")));
        when(articleReader.findPublishedSnapshot(2)).thenReturn(Optional.of(article));
        when(assetReader.findAllById(any())).thenReturn(Map.of(
                201L, archive(201, "game.zip", "game.zip", MediaAssetStatus.READY),
                301L, asset(301, MediaKind.IMAGE, "screenshot.jpg"),
                302L, asset(302, MediaKind.VIDEO, "trailer.mp4"),
                304L, archive(304, "extras.zip", "extras.zip", MediaAssetStatus.READY)));

        var game = (ContentArticleDetailView.GameContentView) service.getPublicDetail(2).orElseThrow().content();
        assertEquals(List.of("301", "302"), game.media().stream().map(item -> item.source().id()).toList());
        assertEquals(List.of("Screenshot", "Trailer"), game.media().stream().map(ContentArticleDetailView.GameMediaView::label).toList());
        assertEquals("image/jpeg", game.media().getFirst().source().mimeType());
        verify(assetReader).findAllById(java.util.Set.of(201L, 202L, 301L, 302L, 303L, 304L));
    }

    /**
     * 有修订稿时编辑器拿到修订稿里的那一版：改过的章节带正文、字数按那一版算，
     * 没改过的沿用线上的字数与发布时间，新加的章节还没有 id；状态、版本仍是作品本身的。
     */
    @Test
    void theEditorLoadsThePendingRevisionInsteadOfTheOnlineVersion() {
        Instant now = Instant.parse("2026-07-18T12:00:00Z");
        ContentArticle live = new ContentArticle(
                3, 9, ArticleType.LITERATURE, ArticleStatus.PUBLISHED, ArticleVisibility.PUBLIC, "线上标题", "简介",
                "<p>介绍</p>", null, ContentRating.GENERAL, now, now, now, 5, List.of(), new ArticleStatistics(0, 0, 0, 0),
                new LiteratureContent(30, 1, List.of(
                        new LiteratureContent.Chapter(301, 0, "第一章", 10, now),
                        new LiteratureContent.Chapter(302, 1, "第二章", 20, now))),
                null
        );
        when(articleReader.findById(3)).thenReturn(Optional.of(live));
        when(assetReader.findAllById(any())).thenReturn(Map.of());
        when(sanitizer.sanitizeBody("<p>改后的第二章</p>")).thenReturn(new RichTextSanitizerPort.SanitizedBody(
                "<p>改后的第二章</p>", "改后的第二章", RichTextSanitizerPort.EmbeddedImages.NONE));
        when(sanitizer.sanitizeBody("<p>第三章</p>")).thenReturn(new RichTextSanitizerPort.SanitizedBody(
                "<p>第三章</p>", "第三章", RichTextSanitizerPort.EmbeddedImages.NONE));
        when(revisions.find(3)).thenReturn(Optional.of(new ArticleRevisionPort.StoredRevision(
                ArticleRevisionStatus.REJECTED,
                new CreateContentArticleCommand(ArticleType.LITERATURE, null, ArticleVisibility.PUBLIC, "修订后的标题",
                        "简介", "<p>介绍</p>", null, ContentRating.GENERAL, List.of(), List.of(),
                        new CreateContentArticleCommand.LiteratureCommand(List.of(
                                new CreateContentArticleCommand.LiteratureChapterCommand(301L, "第一章", null),
                                new CreateContentArticleCommand.LiteratureChapterCommand(302L, "第二章", "<p>改后的第二章</p>"),
                                new CreateContentArticleCommand.LiteratureChapterCommand(null, "第三章", "<p>第三章</p>")))),
                "第二章改得不对", now, now.plusSeconds(60))));

        EditableContentArticleView editable = service.getEditableDetail(3, 9).orElseThrow();

        assertEquals("修订后的标题", editable.article().title());
        assertEquals(ArticleStatus.PUBLISHED, editable.article().status());
        assertEquals(5, editable.article().version());
        assertEquals(ArticleRevisionStatus.REJECTED, editable.revision().status());
        assertEquals("第二章改得不对", editable.revision().rejectionReason());
        var literature = (ContentArticleDetailView.LiteratureContentView) editable.article().content();
        var chapters = literature.chapters();
        assertEquals("301", chapters.get(0).id());
        assertNull(chapters.get(0).bodyHtml());
        assertEquals(10, chapters.get(0).wordCount());
        assertEquals(now, chapters.get(0).publishedAt());
        assertEquals("<p>改后的第二章</p>", chapters.get(1).bodyHtml());
        assertEquals(6, chapters.get(1).wordCount());
        assertNull(chapters.get(2).id());
        assertNull(chapters.get(2).publishedAt());
        assertEquals(19, literature.wordCount());
    }

    @Test
    void getPublicDetailChecksPassAndCommentAtMostOnceWhenBothBodyAndDownloadsAreGated() {
        ArticleParticipationPort participation = mock(ArticleParticipationPort.class);
        ViewerAccessPassPort passes = mock(ViewerAccessPassPort.class);
        CachedContentArticleDetails cached = mock(CachedContentArticleDetails.class);
        when(participation.hasVisibleComment(1L, 10L)).thenReturn(true);
        when(passes.activePassRating(10L)).thenReturn(Optional.empty());

        Instant now = Instant.parse("2026-07-18T12:00:00Z");
        ContentArticleDetailView cachedView = new ContentArticleDetailView(
                "1", "9", ArticleType.VIDEO, ArticleStatus.PUBLISHED, ArticleVisibility.PUBLIC, "Video", "Summary",
                "<p>Public</p><div data-hide=\"reply\"><p>Reply secret</p></div><div data-hide=\"pass\"><p>Pass secret</p></div>",
                ContentRating.GENERAL, now, now, 0, List.of("tag"), List.of(), null, null,
                new ContentArticleDetailView.StatisticsView(10, 2, 3, 4),
                new ContentArticleDetailView.VideoContentView("VIDEO", List.of()),
                new ContentArticleDetailView.DownloadsView(
                        List.of(
                                new ContentArticleDetailView.DownloadResourceView(
                                        "101", "one.mp4", "VIDEO", 100L, DownloadPolicy.REPLY, false),
                                new ContentArticleDetailView.DownloadResourceView(
                                        "103", "two.mp4", "VIDEO", 100L, DownloadPolicy.PASS, false)),
                        DownloadPolicy.PASS,
                        false));
        when(cached.read(1L)).thenReturn(Optional.of(cachedView));

        var assembler = new ArticleDetailViewAssembler(assetReader, deliveryPort, taxonomyReader, Optional.empty());
        var detailService = new ContentArticleDetailQueryService(
                articleReader,
                assembler,
                revisions,
                new ArticleRevisionViewAssembler(assetReader, deliveryPort, taxonomyCatalog, sanitizer),
                cached,
                new ContentBodyAccessService(new JsoupContentBodyPolicy(), participation, passes),
                ContentPolicyTestFixture.allowingReads());

        ContentArticleDetailView result = detailService.getPublicDetail(1L, 10L).orElseThrow();

        assertTrue(result.bodyHtml().contains("Reply secret"));
        assertFalse(result.bodyHtml().contains("Pass secret"));
        assertFalse(result.downloads().ebookAllowed());
        assertTrue(result.downloads().resources().get(0).allowed());
        assertFalse(result.downloads().resources().get(1).allowed());
        verify(participation, times(1)).hasVisibleComment(1L, 10L);
        verify(passes, times(1)).activePassRating(10L);
    }

    private static ContentArticleDetailView.GameReleaseView firstRelease(ContentArticleDetailView detail) {
        return ((ContentArticleDetailView.GameContentView) detail.content()).releases().getFirst();
    }

    private ContentArticle gameArticle() {
        return gameArticle(List.of());
    }

    private ContentArticle gameArticle(List<GameContent.GameMedia> media) {
        Instant now = Instant.parse("2026-07-18T12:00:00Z");
        return new ContentArticle(
                2, 9, ArticleType.GAME, ArticleStatus.PUBLISHED, ArticleVisibility.PUBLIC, "Game", "Summary",
                "<p>Body</p>", null, ContentRating.GENERAL, now, now, now, 0, List.of(),
                new ArticleStatistics(0, 0, 0, 0),
                new GameContent("Studio", "Godot", LocalDate.parse("2026-07-01"), List.of(
                        new GameContent.GameRelease(31, "1.0", null, "", 0,
                                List.of(
                                        new GameContent.GamePackage(41, 201, "", GamePlatform.WINDOWS, GameArchitecture.X64, 0),
                                        new GameContent.GamePackage(42, 202, "", GamePlatform.LINUX, GameArchitecture.ANY, 1)
                                ),
                                List.of(new GameContent.GameDownloadLink(51, "百度网盘", "https://pan.baidu.com/s/1abc", "qwer", GamePlatform.OTHER, 0)))
                ), media),
                null
        );
    }

    private MediaAsset archive(long id, String key, String originalFilename, MediaAssetStatus status) {
        Instant now = Instant.parse("2026-07-18T12:00:00Z");
        return new MediaAsset(
                id, 9, "S3", "content", key, null, originalFilename, MediaKind.ARCHIVE,
                "application/zip", 100, "a".repeat(64), null, null, null, status, Map.of(), now, now, 0
        );
    }

    private ContentArticle videoArticle(ArticleVisibility visibility) {
        Instant now = Instant.parse("2026-07-18T12:00:00Z");
        return new ContentArticle(
                1, 9, ArticleType.VIDEO, ArticleStatus.PUBLISHED, visibility, "Video", "Summary",
                "<p>Body</p>", null, ContentRating.GENERAL, now, now, now, 0, List.of("tag"),
                new ArticleStatistics(10, 2, 3, 4),
                new VideoContent(List.of(
                        new VideoContent.VideoEpisode(11, "One", 0, 101, null, 1_000L, List.of(
                                new VideoContent.VideoSubtitle(21, 102, "zh-CN", "中文", SubtitleFormat.VTT, true, 0)
                        )),
                        new VideoContent.VideoEpisode(12, "Two", 1, 103, null, 2_000L, List.of())
                )),
                null
        );
    }

    private MediaAsset asset(long id, MediaKind kind, String key) {
        Instant now = Instant.parse("2026-07-18T12:00:00Z");
        return new MediaAsset(
                id, 9, "S3", "content", key, null, key, kind,
                kind == MediaKind.SUBTITLE ? "text/vtt" : kind == MediaKind.IMAGE ? "image/jpeg" : "video/mp4", 100, "a".repeat(64),
                null, null, 1_000L, MediaAssetStatus.READY, Map.of(), now, now, 0
        );
    }
}
