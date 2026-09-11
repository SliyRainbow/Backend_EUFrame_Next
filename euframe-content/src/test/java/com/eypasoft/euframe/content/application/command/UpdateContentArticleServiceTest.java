package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.content.application.port.out.CreateContentArticlePort;
import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.content.application.port.out.TaxonomyCatalogPort;
import com.eypasoft.euframe.content.application.port.out.UpdateContentArticlePort;
import com.eypasoft.euframe.content.domain.model.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class UpdateContentArticleServiceTest {

    private static final Instant NOW = Instant.parse("2026-07-19T00:00:00Z");

    @Test
    void preservesEpisodeIdentityAndWithdrawsPublishedEditForReview() {
        UpdateContentArticlePort updates = mock(UpdateContentArticlePort.class);
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        when(settings.requireReviewBeforePublish()).thenReturn(true);
        when(updates.findState(7)).thenReturn(Optional.of(new UpdateContentArticlePort.ArticleEditState(
                7, 9, ArticleType.VIDEO, ArticleStatus.PUBLISHED, NOW.minusSeconds(3600), 3
        )));
        when(updates.update(eq(7L), eq(9L), eq(3L), any())).thenAnswer(invocation -> {
            ContentArticleWriteModel model = invocation.getArgument(3);
            assertEquals(ArticleStatus.IN_REVIEW, model.status());
            var video = (ContentArticleWriteModel.VideoWriteModel) model.content();
            assertEquals(77L, video.episodes().getFirst().episodeId());
            return 4L;
        });
        UpdateContentArticleService service = service(updates, settings);

        var result = service.update(7, 9, 3, videoCommand(77L));

        assertEquals(4, result.version());
    }

    @Test
    void rejectsStaleVersionBeforeWriting() {
        UpdateContentArticlePort updates = mock(UpdateContentArticlePort.class);
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        when(updates.findState(7)).thenReturn(Optional.of(new UpdateContentArticlePort.ArticleEditState(
                7, 9, ArticleType.VIDEO, ArticleStatus.DRAFT, null, 4
        )));
        UpdateContentArticleService service = service(updates, settings);

        assertThrows(BusinessException.class, () -> service.update(7, 9, 3, videoCommand(77L)));
        verify(updates, never()).update(anyLong(), anyLong(), anyLong(), any());
    }

    private UpdateContentArticleService service(UpdateContentArticlePort updates, RuntimeSettingsProvider settings) {
        MediaAssetReader assets = mock(MediaAssetReader.class);
        when(assets.findAllById(any())).thenReturn(Map.of(101L, asset()));
        CreateContentArticleService preparer = new CreateContentArticleService(
                assets, mock(CreateContentArticlePort.class), mock(TaxonomyCatalogPort.class), html -> html, settings,
                new ObjectMapper(), Clock.fixed(NOW, ZoneOffset.UTC)
        );
        return new UpdateContentArticleService(
                updates, preparer, settings, Clock.fixed(NOW, ZoneOffset.UTC)
        );
    }

    private CreateContentArticleCommand videoCommand(Long episodeId) {
        return new CreateContentArticleCommand(
                ArticleType.VIDEO, ArticleStatus.PUBLISHED, ArticleVisibility.PUBLIC, "updated-video",
                "Updated", "Summary", "<p>Body</p>", null, ContentRating.GENERAL, List.of("tag"), List.of(),
                new CreateContentArticleCommand.VideoCommand(List.of(
                        new CreateContentArticleCommand.VideoEpisodeCommand(
                                episodeId, "Episode", 0, 101, null, false, List.of()
                        )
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
