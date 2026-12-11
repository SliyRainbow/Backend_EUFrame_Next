package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.content.application.port.out.CreateContentArticlePort;
import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.content.application.port.out.TaxonomyCatalogPort;
import com.eypasoft.euframe.content.application.query.ContentTaxonomyView;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ArticleVisibility;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.content.domain.model.GalleryLayout;
import com.eypasoft.euframe.content.domain.model.GameArchitecture;
import com.eypasoft.euframe.content.domain.model.GamePlatform;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.content.domain.model.MediaAssetStatus;
import com.eypasoft.euframe.content.domain.model.MediaKind;
import com.eypasoft.euframe.content.domain.model.SubtitleFormat;

class CreateContentArticleServiceTest {

    @Test
    void turnsPublicSubmissionIntoReviewAndUsesVerifiedAssetMetadata() {
        MediaAssetReader assets = mock(MediaAssetReader.class);
        CreateContentArticlePort port = mock(CreateContentArticlePort.class);
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        when(settings.requireReviewBeforePublish()).thenReturn(true);
        when(assets.findAllById(any())).thenReturn(Map.of(
                101L, asset(101, 9, MediaKind.VIDEO, 12_000L),
                102L, asset(102, 9, MediaKind.SUBTITLE, null)
        ));
        when(port.create(any(), eq(9L), anyString(), any())).thenAnswer(invocation -> {
            ContentArticleWriteModel model = invocation.getArgument(3);
            assertEquals(ArticleStatus.IN_REVIEW, model.status());
            assertEquals("<p>Hello</p>", model.sanitizedBodyHtml());
            var video = (ContentArticleWriteModel.VideoWriteModel) model.content();
            assertEquals(12_000L, video.episodes().getFirst().durationMs());
            return new CreateContentArticlePort.CreateResult(88, 0, false);
        });
        CreateContentArticleService service = service(assets, port, settings);

        var result = service.create(UUID.randomUUID(), 9, videoCommand("<p>Hello</p><script>alert(1)</script>"));

        assertEquals("88", result.articleId());
    }

    @Test
    void rejectsAssetsOwnedByAnotherUserBeforeWriting() {
        MediaAssetReader assets = mock(MediaAssetReader.class);
        CreateContentArticlePort port = mock(CreateContentArticlePort.class);
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        when(settings.requireReviewBeforePublish()).thenReturn(false);
        when(assets.findAllById(any())).thenReturn(Map.of(
                101L, asset(101, 10, MediaKind.VIDEO, 1_000L),
                102L, asset(102, 9, MediaKind.SUBTITLE, null)
        ));
        CreateContentArticleService service = service(assets, port, settings);

        assertThrows(BusinessException.class, () -> service.create(UUID.randomUUID(), 9, videoCommand("<p>Body</p>")));
        verifyNoInteractions(port);
    }

    @Test
    void registersTheAuthorsOwnBodyImagesButNotExternalOnes() {
        MediaAssetReader assets = mock(MediaAssetReader.class);
        CreateContentArticlePort port = mock(CreateContentArticlePort.class);
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        when(assets.findAllById(any())).thenReturn(Map.of(
                101L, asset(101, 9, MediaKind.VIDEO, 1_000L),
                102L, asset(102, 9, MediaKind.SUBTITLE, null),
                103L, asset(103, 9, MediaKind.IMAGE, null)
        ));
        when(port.create(any(), eq(9L), anyString(), any())).thenAnswer(invocation -> {
            ContentArticleWriteModel model = invocation.getArgument(3);
            assertEquals(List.of(103L), model.bodyImageAssetIds());
            return new CreateContentArticlePort.CreateResult(88, 0, false);
        });
        CreateContentArticleService service = service(assets, port, settings);

        service.create(UUID.randomUUID(), 9, videoCommand("""
                <p><img src="/api/v1/media/103/content" alt="插图"></p>
                <p><img src="https://cdn.eqmemory.cn/uploads/legacy.png" alt="老站图片"></p>
                <p><img src="/api/v1/media/103/content" alt="同一张图再用一次"></p>
                """));

        verify(port).create(any(), eq(9L), anyString(), any());
    }

    @Test
    void rejectsBodyImagesThatBelongToAnotherUser() {
        MediaAssetReader assets = mock(MediaAssetReader.class);
        CreateContentArticlePort port = mock(CreateContentArticlePort.class);
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        when(assets.findAllById(any())).thenReturn(Map.of(
                101L, asset(101, 9, MediaKind.VIDEO, 1_000L),
                102L, asset(102, 9, MediaKind.SUBTITLE, null),
                103L, asset(103, 10, MediaKind.IMAGE, null)
        ));
        CreateContentArticleService service = service(assets, port, settings);

        BusinessException error = assertThrows(BusinessException.class, () -> service.create(UUID.randomUUID(), 9,
                videoCommand("<p><img src=\"/api/v1/media/103/content\" alt=\"别人的图\"></p>")));

        assertEquals(403, error.getStatus());
        verifyNoInteractions(port);
    }

    @Test
    void preparesGalleryImagesInOrderAndDefaultsTheLayoutToMasonry() {
        MediaAssetReader assets = mock(MediaAssetReader.class);
        CreateContentArticlePort port = mock(CreateContentArticlePort.class);
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        when(assets.findAllById(any())).thenReturn(Map.of(
                201L, asset(201, 9, MediaKind.IMAGE, null),
                202L, asset(202, 9, MediaKind.IMAGE, null)
        ));
        when(port.create(any(), eq(9L), anyString(), any())).thenAnswer(invocation -> {
            ContentArticleWriteModel model = invocation.getArgument(3);
            var gallery = (ContentArticleWriteModel.GalleryWriteModel) model.content();
            assertEquals(GalleryLayout.MASONRY, gallery.layout());
            assertEquals(List.of(202L, 201L), gallery.images().stream()
                    .map(ContentArticleWriteModel.GalleryImageWriteModel::imageAssetId).toList());
            assertEquals("第一页", gallery.images().getFirst().caption());
            assertNull(gallery.images().getFirst().altText());
            return new CreateContentArticlePort.CreateResult(90, 0, false);
        });

        service(assets, port, settings).create(UUID.randomUUID(), 9, galleryCommand("<p>说明</p>", List.of(
                new CreateContentArticleCommand.GalleryImageCommand(null, 202, 0, null, " 第一页 ", "  "),
                new CreateContentArticleCommand.GalleryImageCommand(null, 201, 1, "封底", null, null)
        )));

        verify(port).create(any(), eq(9L), anyString(), any());
    }

    @Test
    void rejectsImagesInsideTheGalleryDescription() {
        MediaAssetReader assets = mock(MediaAssetReader.class);
        CreateContentArticlePort port = mock(CreateContentArticlePort.class);
        when(assets.findAllById(any())).thenReturn(Map.of(201L, asset(201, 9, MediaKind.IMAGE, null)));
        CreateContentArticleService service = service(assets, port, mock(RuntimeSettingsProvider.class));

        BusinessException error = assertThrows(BusinessException.class, () -> service.create(UUID.randomUUID(), 9,
                galleryCommand("<p><img src=\"https://cdn.eqmemory.cn/uploads/a.png\" alt=\"\"></p>", List.of(
                        new CreateContentArticleCommand.GalleryImageCommand(null, 201, 0, null, null, null)
                ))));

        assertTrue(error.getMessage().contains("图集区"));
        verifyNoInteractions(port);
    }

    @Test
    void requiresAnImageToSubmitAGalleryButNotToSaveADraft() {
        CreateContentArticlePort port = mock(CreateContentArticlePort.class);
        when(port.create(any(), eq(9L), anyString(), any())).thenReturn(new CreateContentArticlePort.CreateResult(91, 0, false));
        CreateContentArticleService service = service(mock(MediaAssetReader.class), port, mock(RuntimeSettingsProvider.class));

        assertThrows(BusinessException.class, () -> service.create(UUID.randomUUID(), 9, galleryCommand("", List.of())));
        var draft = new CreateContentArticleCommand(
                ArticleType.GALLERY, ArticleStatus.DRAFT, ArticleVisibility.PUBLIC, "空图集草稿", null, "", null,
                ContentRating.GENERAL, List.of(), List.of(), new CreateContentArticleCommand.GalleryCommand(null, List.of())
        );
        assertEquals("91", service.create(UUID.randomUUID(), 9, draft).articleId());
    }

    @Test
    void aNovelIsSubmittedTogetherWithItsChaptersInOneGo() {
        CreateContentArticlePort port = mock(CreateContentArticlePort.class);
        when(port.create(any(), eq(9L), anyString(), any())).thenReturn(new CreateContentArticlePort.CreateResult(92, 0, false));
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        when(settings.requireReviewBeforePublish()).thenReturn(true);
        CreateContentArticleService service = service(mock(MediaAssetReader.class), port, settings);

        assertThrows(BusinessException.class, () -> service.create(UUID.randomUUID(), 9, novel(ArticleStatus.PUBLISHED)));
        BusinessException blank = assertThrows(BusinessException.class, () -> service.create(UUID.randomUUID(), 9,
                novel(ArticleStatus.PUBLISHED, chapter(null, "第一章", "<p> </p>"))));
        assertTrue(blank.getMessage().contains("第一章"));
        verifyNoInteractions(port);

        assertEquals("92", service.create(UUID.randomUUID(), 9, novel(ArticleStatus.DRAFT)).articleId());
        service.create(UUID.randomUUID(), 9, novel(ArticleStatus.PUBLISHED,
                chapter(null, " 第一章 ", "<p>晨光<script>x</script></p>"), chapter(null, "第二章", "<p>正午</p>")));
        verify(port).create(any(), eq(9L), anyString(), argThat(model ->
                model.status() == ArticleStatus.IN_REVIEW
                        && model.content() instanceof ContentArticleWriteModel.LiteratureWriteModel literature
                        && literature.chapters().size() == 2
                        && literature.chapters().getFirst().title().equals("第一章")
                        && literature.chapters().getFirst().text().sanitizedBodyHtml().equals("<p>晨光</p>")
                        && literature.chapters().getFirst().text().wordCount() == 2
                        && literature.chapters().get(1).position() == 1));
    }

    @Test
    void chapterImagesMustBelongToTheAuthorAndANewNovelCannotReuseChapterIds() {
        MediaAssetReader assets = mock(MediaAssetReader.class);
        when(assets.findAllById(any())).thenReturn(Map.of(301L, asset(301, 10, MediaKind.IMAGE, null)));
        CreateContentArticlePort port = mock(CreateContentArticlePort.class);
        CreateContentArticleService service = service(assets, port, mock(RuntimeSettingsProvider.class));

        BusinessException foreignImage = assertThrows(BusinessException.class, () -> service.create(UUID.randomUUID(), 9,
                novel(ArticleStatus.DRAFT, chapter(null, "插图", "<p><img src=\"/api/v1/media/301/content\"></p>"))));
        assertEquals(403, foreignImage.getStatus());
        assertThrows(BusinessException.class, () -> service.create(UUID.randomUUID(), 9,
                novel(ArticleStatus.DRAFT, chapter(5L, "第一章", "<p>正文</p>"))));
        verifyNoInteractions(port);
    }

    private CreateContentArticleCommand novel(ArticleStatus status, CreateContentArticleCommand.LiteratureChapterCommand... chapters) {
        return new CreateContentArticleCommand(
                ArticleType.LITERATURE, status, ArticleVisibility.PUBLIC, "小说", null, "<p>作品介绍</p>", null,
                ContentRating.GENERAL, List.of(), List.of(), new CreateContentArticleCommand.LiteratureCommand(List.of(chapters))
        );
    }

    private static CreateContentArticleCommand.LiteratureChapterCommand chapter(Long id, String title, String bodyHtml) {
        return new CreateContentArticleCommand.LiteratureChapterCommand(id, title, bodyHtml);
    }

    @Test
    void rejectsTheSameImageTwiceInOneGallery() {
        MediaAssetReader assets = mock(MediaAssetReader.class);
        CreateContentArticlePort port = mock(CreateContentArticlePort.class);
        when(assets.findAllById(any())).thenReturn(Map.of(201L, asset(201, 9, MediaKind.IMAGE, null)));
        CreateContentArticleService service = service(assets, port, mock(RuntimeSettingsProvider.class));

        assertThrows(BusinessException.class, () -> service.create(UUID.randomUUID(), 9, galleryCommand("", List.of(
                new CreateContentArticleCommand.GalleryImageCommand(null, 201, 0, null, null, null),
                new CreateContentArticleCommand.GalleryImageCommand(null, 201, 1, null, null, null)
        ))));
        verifyNoInteractions(port);
    }

    @Test
    void preparesGameReleasesAcceptingLegacyPackagesAndWhitelistedLinks() {
        MediaAssetReader assets = mock(MediaAssetReader.class);
        CreateContentArticlePort port = mock(CreateContentArticlePort.class);
        RuntimeSettingsProvider settings = gameSettings();
        when(assets.findAllById(any())).thenReturn(Map.of(
                301L, asset(301, 9, MediaKind.ARCHIVE, null),
                302L, asset(302, 9, MediaKind.OTHER, null)
        ));
        when(port.create(any(), eq(9L), anyString(), any())).thenAnswer(invocation -> {
            ContentArticleWriteModel model = invocation.getArgument(3);
            var game = (ContentArticleWriteModel.GameWriteModel) model.content();
            assertEquals("Studio", game.developer());
            var release = game.releases().getFirst();
            assertEquals("1.0", release.versionName());
            assertEquals(List.of(301L, 302L), release.packages().stream()
                    .map(ContentArticleWriteModel.GamePackageWriteModel::assetId).toList());
            assertEquals(GamePlatform.OTHER, release.packages().get(1).platform());
            assertEquals(GameArchitecture.ANY, release.packages().get(1).architecture());
            var link = release.links().getFirst();
            assertEquals("https://Pan.Baidu.com/s/1abc", link.url());
            assertEquals("百度网盘", link.label());
            assertEquals("x1y2", link.extractionCode());
            return new CreateContentArticlePort.CreateResult(92, 0, false);
        });

        service(assets, port, settings).create(UUID.randomUUID(), 9, gameCommand(ArticleStatus.PUBLISHED, List.of(
                gameRelease(" 1.0 ", 0,
                        List.of(gamePackage(301, 0, GamePlatform.WINDOWS), gamePackage(302, 1, null)),
                        List.of(gameLink("HTTPS://Pan.Baidu.com/s/1abc", " x1y2 ", 0)))
        )));

        verify(port).create(any(), eq(9L), anyString(), any());
    }

    @Test
    void acceptsLinksOnlyOverHttpsToWhitelistedHostsAndTheirSubdomains() {
        CreateContentArticlePort port = mock(CreateContentArticlePort.class);
        when(port.create(any(), eq(9L), anyString(), any())).thenReturn(new CreateContentArticlePort.CreateResult(93, 0, false));
        CreateContentArticleService service = service(mock(MediaAssetReader.class), port, gameSettings());

        for (String rejected : List.of(
                "http://pan.baidu.com/s/1abc", "https://evil.example/s/1abc", "https://pan.baidu.com@evil.example/s/1",
                "https://pan.baidu.com.evil.example/s/1", "https://pan baidu.com/s/1", "javascript:alert(1)")) {
            assertThrows(BusinessException.class, () -> service.create(UUID.randomUUID(), 9, gameCommand(ArticleStatus.PUBLISHED,
                    List.of(gameRelease("1.0", 0, List.of(), List.of(gameLink(rejected, null, 0)))))), rejected);
        }
        assertEquals("93", service.create(UUID.randomUUID(), 9, gameCommand(ArticleStatus.PUBLISHED, List.of(
                gameRelease("1.0", 0, List.of(), List.of(gameLink("https://www.pan.baidu.com/s/1abc", null, 0)))
        ))).articleId());
        assertThrows(BusinessException.class, () -> service.create(UUID.randomUUID(), 9, gameCommand(ArticleStatus.PUBLISHED,
                List.of(gameRelease("1.0", 0, List.of(), List.of(gameLink("https://pan.baidu.com/s/1abc", "x1 y2", 0)))))));
    }

    @Test
    void requiresADownloadResourceToSubmitAGameButNotToSaveADraft() {
        CreateContentArticlePort port = mock(CreateContentArticlePort.class);
        when(port.create(any(), eq(9L), anyString(), any())).thenReturn(new CreateContentArticlePort.CreateResult(94, 0, false));
        CreateContentArticleService service = service(mock(MediaAssetReader.class), port, gameSettings());

        BusinessException error = assertThrows(BusinessException.class, () -> service.create(UUID.randomUUID(), 9,
                gameCommand(ArticleStatus.PUBLISHED, List.of(gameRelease("1.0", 0, List.of(), List.of())))));
        assertTrue(error.getMessage().contains("下载资源"));
        assertEquals("94", service.create(UUID.randomUUID(), 9,
                gameCommand(ArticleStatus.DRAFT, List.of(gameRelease("1.0", 0, List.of(), List.of())))).articleId());
    }

    @Test
    void rejectsDuplicateVersionNamesASecondUnnamedReleaseAndNonArchivePackages() {
        MediaAssetReader assets = mock(MediaAssetReader.class);
        CreateContentArticlePort port = mock(CreateContentArticlePort.class);
        when(assets.findAllById(any())).thenReturn(Map.of(303L, asset(303, 9, MediaKind.IMAGE, null)));
        CreateContentArticleService service = service(assets, port, gameSettings());

        assertThrows(BusinessException.class, () -> service.create(UUID.randomUUID(), 9, gameCommand(ArticleStatus.DRAFT, List.of(
                gameRelease("v1", 0, List.of(), List.of()), gameRelease("V1", 1, List.of(), List.of())))));
        assertThrows(BusinessException.class, () -> service.create(UUID.randomUUID(), 9, gameCommand(ArticleStatus.DRAFT, List.of(
                gameRelease(null, 0, List.of(), List.of()), gameRelease("  ", 1, List.of(), List.of())))));
        assertThrows(BusinessException.class, () -> service.create(UUID.randomUUID(), 9, gameCommand(ArticleStatus.DRAFT, List.of(
                gameRelease("1.0", 0, List.of(gamePackage(303, 0, null)), List.of())))));
        verifyNoInteractions(port);
    }

    @Test
    void validatesGameShowcaseMediaKindsDuplicatesAndVideoQuota() {
        MediaAssetReader assets = mock(MediaAssetReader.class);
        CreateContentArticlePort port = mock(CreateContentArticlePort.class);
        when(port.create(any(), eq(9L), anyString(), any())).thenReturn(new CreateContentArticlePort.CreateResult(95, 0, false));
        when(assets.findAllById(any())).thenReturn(Map.of(
                301L, asset(301, 9, MediaKind.ARCHIVE, null),
                311L, asset(311, 9, MediaKind.VIDEO, 30_000L),
                312L, asset(312, 9, MediaKind.IMAGE, null),
                313L, asset(313, 9, MediaKind.VIDEO, 10_000L),
                314L, asset(314, 9, MediaKind.VIDEO, 10_000L),
                315L, asset(315, 9, MediaKind.VIDEO, 10_000L),
                316L, asset(316, 9, MediaKind.VIDEO, 10_000L),
                317L, asset(317, 9, MediaKind.VIDEO, 10_000L),
                318L, asset(318, 9, MediaKind.VIDEO, 10_000L)
        ));
        CreateContentArticleService service = service(assets, port, gameSettings());
        var validRelease = List.of(gameRelease("1.0", 0, List.of(gamePackage(301, 0, GamePlatform.WINDOWS)), List.of()));

        assertEquals("95", service.create(UUID.randomUUID(), 9, new CreateContentArticleCommand(
                ArticleType.GAME, ArticleStatus.PUBLISHED, ArticleVisibility.PUBLIC, "Game", null, "", null,
                ContentRating.GENERAL, List.of(), List.of(),
                new CreateContentArticleCommand.GameCommand("Studio", "Godot", null, validRelease, List.of(
                        new CreateContentArticleCommand.GameMediaCommand(311, 0, " 宣传片 "),
                        new CreateContentArticleCommand.GameMediaCommand(312, 1, null)
                ))
        )).articleId());

        assertThrows(BusinessException.class, () -> service.create(UUID.randomUUID(), 9, new CreateContentArticleCommand(
                ArticleType.GAME, ArticleStatus.DRAFT, ArticleVisibility.PUBLIC, "Game", null, "", null,
                ContentRating.GENERAL, List.of(), List.of(),
                new CreateContentArticleCommand.GameCommand("Studio", null, null, validRelease, List.of(
                        new CreateContentArticleCommand.GameMediaCommand(301, 0, "压缩包不能当宣传素材")
                ))
        )));

        assertThrows(BusinessException.class, () -> service.create(UUID.randomUUID(), 9, new CreateContentArticleCommand(
                ArticleType.GAME, ArticleStatus.DRAFT, ArticleVisibility.PUBLIC, "Game", null, "", null,
                ContentRating.GENERAL, List.of(), List.of(),
                new CreateContentArticleCommand.GameCommand("Studio", null, null, validRelease, List.of(
                        new CreateContentArticleCommand.GameMediaCommand(312, 0, "A"),
                        new CreateContentArticleCommand.GameMediaCommand(312, 1, "B")
                ))
        )));

        assertThrows(BusinessException.class, () -> service.create(UUID.randomUUID(), 9, new CreateContentArticleCommand(
                ArticleType.GAME, ArticleStatus.DRAFT, ArticleVisibility.PUBLIC, "Game", null, "", null,
                ContentRating.GENERAL, List.of(), List.of(),
                new CreateContentArticleCommand.GameCommand("Studio", null, null, validRelease, List.of(
                        new CreateContentArticleCommand.GameMediaCommand(311, 0, null),
                        new CreateContentArticleCommand.GameMediaCommand(313, 1, null),
                        new CreateContentArticleCommand.GameMediaCommand(314, 2, null),
                        new CreateContentArticleCommand.GameMediaCommand(315, 3, null),
                        new CreateContentArticleCommand.GameMediaCommand(316, 4, null),
                        new CreateContentArticleCommand.GameMediaCommand(317, 5, null),
                        new CreateContentArticleCommand.GameMediaCommand(318, 6, null)
                ))
        )));
    }

    @Test
    void requiresAtLeastOneTrackWhenSubmittingMusic() {
        MediaAssetReader assets = mock(MediaAssetReader.class);
        CreateContentArticlePort port = mock(CreateContentArticlePort.class);
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        when(settings.requireReviewBeforePublish()).thenReturn(false);
        CreateContentArticleService service = service(assets, port, settings);
        var command = new CreateContentArticleCommand(
                ArticleType.MUSIC, ArticleStatus.PUBLISHED, ArticleVisibility.PUBLIC,
                "Music", null, "", null, ContentRating.GENERAL, List.of(), List.of(),
                new CreateContentArticleCommand.MusicCommand(null, null, null, List.of())
        );

        assertThrows(BusinessException.class, () -> service.create(UUID.randomUUID(), 9, command));
    }

    @Test
    void persistsSubmittedSubcategoriesResolvedToTheirDimension() {
        MediaAssetReader assets = mock(MediaAssetReader.class);
        CreateContentArticlePort port = mock(CreateContentArticlePort.class);
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        when(settings.requireReviewBeforePublish()).thenReturn(false);
        when(assets.findAllById(any())).thenReturn(Map.of(
                101L, asset(101, 9, MediaKind.VIDEO, 1_000L),
                102L, asset(102, 9, MediaKind.SUBTITLE, null)
        ));
        TaxonomyCatalogPort taxonomy = mock(TaxonomyCatalogPort.class);
        when(taxonomy.findCatalog(ArticleType.VIDEO, true)).thenReturn(videoFormatCatalog());
        when(port.create(any(), eq(9L), anyString(), any())).thenAnswer(invocation -> {
            ContentArticleWriteModel model = invocation.getArgument(3);
            assertEquals(1, model.taxonomy().size());
            assertEquals(700L, model.taxonomy().getFirst().dimensionId());
            assertEquals(10L, model.taxonomy().getFirst().termId());
            return new CreateContentArticlePort.CreateResult(88, 0, false);
        });

        service(assets, port, settings, taxonomy)
                .create(UUID.randomUUID(), 9, videoCommand("<p>Body</p>", List.of(10L)));

        verify(port).create(any(), eq(9L), anyString(), any());
    }

    @Test
    void rejectsSubcategoryThatDoesNotBelongToTheArticleType() {
        MediaAssetReader assets = mock(MediaAssetReader.class);
        CreateContentArticlePort port = mock(CreateContentArticlePort.class);
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        when(assets.findAllById(any())).thenReturn(Map.of(
                101L, asset(101, 9, MediaKind.VIDEO, 1_000L),
                102L, asset(102, 9, MediaKind.SUBTITLE, null)
        ));
        TaxonomyCatalogPort taxonomy = mock(TaxonomyCatalogPort.class);
        when(taxonomy.findCatalog(ArticleType.VIDEO, true)).thenReturn(videoFormatCatalog());

        assertThrows(BusinessException.class, () -> service(assets, port, settings, taxonomy)
                .create(UUID.randomUUID(), 9, videoCommand("<p>Body</p>", List.of(999L))));
        verifyNoInteractions(port);
    }

    @Test
    void rejectsMultipleTermsInASingleSelectionDimension() {
        MediaAssetReader assets = mock(MediaAssetReader.class);
        CreateContentArticlePort port = mock(CreateContentArticlePort.class);
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        when(assets.findAllById(any())).thenReturn(Map.of(
                101L, asset(101, 9, MediaKind.VIDEO, 1_000L),
                102L, asset(102, 9, MediaKind.SUBTITLE, null)
        ));
        TaxonomyCatalogPort taxonomy = mock(TaxonomyCatalogPort.class);
        when(taxonomy.findCatalog(ArticleType.VIDEO, true)).thenReturn(singleSelectionCatalog());

        assertThrows(BusinessException.class, () -> service(assets, port, settings, taxonomy)
                .create(UUID.randomUUID(), 9, videoCommand("<p>Body</p>", List.of(10L, 11L))));
        verifyNoInteractions(port);
    }

    private ContentTaxonomyView.Catalog videoFormatCatalog() {
        return new ContentTaxonomyView.Catalog(List.of(new ContentTaxonomyView.Dimension(
                700L, ArticleType.VIDEO, "format", "视频形式", "Format", null,
                ContentTaxonomyView.SelectionMode.MULTI, true, 10, List.of(
                        term(10L, 700L, "animations"), term(11L, 700L, "pmv")
                )
        )));
    }

    private ContentTaxonomyView.Catalog singleSelectionCatalog() {
        return new ContentTaxonomyView.Catalog(List.of(new ContentTaxonomyView.Dimension(
                700L, ArticleType.VIDEO, "format", "视频形式", "Format", null,
                ContentTaxonomyView.SelectionMode.SINGLE, true, 10, List.of(
                        term(10L, 700L, "animations"), term(11L, 700L, "pmv")
                )
        )));
    }

    private ContentTaxonomyView.Term term(long id, long dimensionId, String key) {
        return new ContentTaxonomyView.Term(id, dimensionId, key, key, key, null, null, true, 0);
    }

    private CreateContentArticleService service(
            MediaAssetReader assets, CreateContentArticlePort port, RuntimeSettingsProvider settings
    ) {
        return service(assets, port, settings, mock(TaxonomyCatalogPort.class));
    }

    private CreateContentArticleService service(
            MediaAssetReader assets, CreateContentArticlePort port, RuntimeSettingsProvider settings,
            TaxonomyCatalogPort taxonomyCatalog
    ) {
        return new CreateContentArticleService(
                assets, port, taxonomyCatalog,
                new StubRichTextSanitizer(),
                settings, new ObjectMapper(),
                Clock.fixed(Instant.parse("2026-07-19T00:00:00Z"), ZoneOffset.UTC)
        );
    }

    private CreateContentArticleCommand videoCommand(String html) {
        return videoCommand(html, List.of());
    }

    private CreateContentArticleCommand videoCommand(String html, List<Long> taxonomyTermIds) {
        return new CreateContentArticleCommand(
                ArticleType.VIDEO, ArticleStatus.PUBLISHED, ArticleVisibility.PUBLIC, "Video",
                "Summary", html, null, ContentRating.GENERAL, List.of("tag"), taxonomyTermIds,
                new CreateContentArticleCommand.VideoCommand(List.of(
                        new CreateContentArticleCommand.VideoEpisodeCommand(
                                "Episode", 0, 101, null, List.of(
                                new CreateContentArticleCommand.VideoSubtitleCommand(
                                        102, "zh-CN", "中文", SubtitleFormat.VTT, true, 0
                                )
                        ))
                ))
        );
    }

    private CreateContentArticleCommand galleryCommand(
            String html, List<CreateContentArticleCommand.GalleryImageCommand> images
    ) {
        return new CreateContentArticleCommand(
                ArticleType.GALLERY, ArticleStatus.PUBLISHED, ArticleVisibility.PUBLIC, "图集", null, html, null,
                ContentRating.GENERAL, List.of(), List.of(), new CreateContentArticleCommand.GalleryCommand(null, images)
        );
    }

    private RuntimeSettingsProvider gameSettings() {
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        when(settings.downloadPolicy()).thenReturn(new RuntimeSettingsProvider.DownloadPolicy(
                true, new RuntimeSettingsProvider.DownloadPolicy.Tier(20, 200),
                new RuntimeSettingsProvider.DownloadPolicy.Tier(60, 600), 400, List.of("pan.baidu.com")));
        return settings;
    }

    private CreateContentArticleCommand gameCommand(
            ArticleStatus status, List<CreateContentArticleCommand.GameReleaseCommand> releases
    ) {
        return new CreateContentArticleCommand(
                ArticleType.GAME, status, ArticleVisibility.PUBLIC, "游戏", null, "<p>介绍</p>", null,
                ContentRating.GENERAL, List.of(), List.of(),
                new CreateContentArticleCommand.GameCommand(" Studio ", null, null, releases)
        );
    }

    private CreateContentArticleCommand.GameReleaseCommand gameRelease(
            String versionName, int position,
            List<CreateContentArticleCommand.GamePackageCommand> packages,
            List<CreateContentArticleCommand.GameDownloadLinkCommand> links
    ) {
        return new CreateContentArticleCommand.GameReleaseCommand(null, versionName, null, null, position, packages, links);
    }

    private CreateContentArticleCommand.GamePackageCommand gamePackage(long assetId, int position, GamePlatform platform) {
        return new CreateContentArticleCommand.GamePackageCommand(null, assetId, null, platform, null, position);
    }

    private CreateContentArticleCommand.GameDownloadLinkCommand gameLink(String url, String code, int position) {
        return new CreateContentArticleCommand.GameDownloadLinkCommand(null, " 百度网盘 ", url, code, null, position);
    }

    private MediaAsset asset(long id, long ownerId, MediaKind kind, Long duration) {
        Instant now = Instant.parse("2026-07-19T00:00:00Z");
        return new MediaAsset(
                id, ownerId, "S3", "content", "asset/" + id, null, "asset", kind,
                kind == MediaKind.VIDEO ? "video/mp4" : "text/vtt", 100, "a".repeat(64),
                null, null, duration, MediaAssetStatus.READY, Map.of(), now, now, 0
        );
    }
}
