package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.content.application.port.out.CreateContentArticlePort;
import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.content.application.port.out.TaxonomyCatalogPort;
import com.eypasoft.euframe.content.application.query.ContentTaxonomyView;
import com.eypasoft.euframe.content.domain.model.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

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
    void requiresAtLeastOneTrackWhenSubmittingMusic() {
        MediaAssetReader assets = mock(MediaAssetReader.class);
        CreateContentArticlePort port = mock(CreateContentArticlePort.class);
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        when(settings.requireReviewBeforePublish()).thenReturn(false);
        CreateContentArticleService service = service(assets, port, settings);
        var command = new CreateContentArticleCommand(
                ArticleType.MUSIC, ArticleStatus.PUBLISHED, ArticleVisibility.PUBLIC, null,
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
                html -> html.replaceAll("(?s)<script.*?</script>", ""),
                settings, new ObjectMapper(),
                Clock.fixed(Instant.parse("2026-07-19T00:00:00Z"), ZoneOffset.UTC)
        );
    }

    private CreateContentArticleCommand videoCommand(String html) {
        return videoCommand(html, List.of());
    }

    private CreateContentArticleCommand videoCommand(String html, List<Long> taxonomyTermIds) {
        return new CreateContentArticleCommand(
                ArticleType.VIDEO, ArticleStatus.PUBLISHED, ArticleVisibility.PUBLIC, "video", "Video",
                "Summary", html, null, ContentRating.GENERAL, List.of("tag"), taxonomyTermIds,
                new CreateContentArticleCommand.VideoCommand(List.of(
                        new CreateContentArticleCommand.VideoEpisodeCommand(
                                "Episode", 0, 101, null, false, List.of(
                                new CreateContentArticleCommand.VideoSubtitleCommand(
                                        102, "zh-CN", "中文", SubtitleFormat.VTT, true, 0
                                )
                        ))
                ))
        );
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
