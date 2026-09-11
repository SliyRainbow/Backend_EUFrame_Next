package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.application.port.out.ArticleTaxonomyReader;
import com.eypasoft.euframe.content.application.port.out.ContentArticleReader;
import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.domain.model.*;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ContentArticleDetailQueryServiceTest {

    private final ContentArticleReader articleReader = mock(ContentArticleReader.class);
    private final MediaAssetReader assetReader = mock(MediaAssetReader.class);
    private final MediaDeliveryPort deliveryPort = (asset, disposition) ->
            new MediaDeliveryPort.AccessGrant(
                    "https://cdn.example/" + asset.storageKey(), Instant.parse("2026-07-19T01:00:00Z"));
    private final ArticleTaxonomyReader taxonomyReader = mock(ArticleTaxonomyReader.class);
    private final ContentArticleDetailQueryService service = new ContentArticleDetailQueryService(
            articleReader, assetReader, deliveryPort, taxonomyReader, Optional.empty()
    );

    @Test
    void assemblesMultipleEpisodesWithTheirOwnSubtitlesUsingOneAssetBatch() {
        ContentArticle article = videoArticle(ArticleVisibility.PUBLIC);
        when(articleReader.findById(1)).thenReturn(Optional.of(article));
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

    @Test
    void hidesPrivateArticlesFromThePublicUseCase() {
        when(articleReader.findById(1)).thenReturn(Optional.of(videoArticle(ArticleVisibility.PRIVATE)));

        assertTrue(service.getPublicDetail(1).isEmpty());
    }

    @Test
    void letsTheAuthorLoadPrivateEditableDetailWithVersion() {
        when(articleReader.findById(1)).thenReturn(Optional.of(videoArticle(ArticleVisibility.PRIVATE)));
        when(assetReader.findAllById(any())).thenReturn(Map.of(
                101L, asset(101, MediaKind.VIDEO, "one.mp4"),
                102L, asset(102, MediaKind.SUBTITLE, "one.vtt"),
                103L, asset(103, MediaKind.VIDEO, "two.mp4")
        ));

        ContentArticleDetailView detail = service.getEditableDetail(1, 9).orElseThrow();

        assertEquals(0, detail.version());
        assertTrue(service.getEditableDetail(1, 10).isEmpty());
    }

    @Test
    void refusesToServePublishedContentWithMissingRequiredMedia() {
        when(articleReader.findById(1)).thenReturn(Optional.of(videoArticle(ArticleVisibility.PUBLIC)));
        when(assetReader.findAllById(any())).thenReturn(Map.of());

        assertThrows(IllegalStateException.class, () -> service.getPublicDetail(1));
    }

    private ContentArticle videoArticle(ArticleVisibility visibility) {
        Instant now = Instant.parse("2026-07-18T12:00:00Z");
        return new ContentArticle(
                1, 9, ArticleType.VIDEO, ArticleStatus.PUBLISHED, visibility, "video", "Video", "Summary",
                "<p>Body</p>", null, ContentRating.GENERAL, now, now, now, 0, List.of("tag"),
                new ArticleStatistics(10, 2, 3, 4),
                new VideoContent(List.of(
                        new VideoContent.VideoEpisode(11, "One", 0, 101, null, 1_000L, false, List.of(
                                new VideoContent.VideoSubtitle(21, 102, "zh-CN", "中文", SubtitleFormat.VTT, true, 0)
                        )),
                        new VideoContent.VideoEpisode(12, "Two", 1, 103, null, 2_000L, false, List.of())
                ))
        );
    }

    private MediaAsset asset(long id, MediaKind kind, String key) {
        Instant now = Instant.parse("2026-07-18T12:00:00Z");
        return new MediaAsset(
                id, 9, "S3", "content", key, null, key, kind,
                kind == MediaKind.SUBTITLE ? "text/vtt" : "video/mp4", 100, "a".repeat(64),
                null, null, 1_000L, MediaAssetStatus.READY, Map.of(), now, now, 0
        );
    }
}
