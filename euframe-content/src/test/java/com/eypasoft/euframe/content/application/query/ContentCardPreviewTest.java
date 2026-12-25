package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.api.query.ContentFeedView;

import com.eypasoft.euframe.content.application.port.out.ContentFeedReader;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.content.api.model.MediaAssetStatus;
import com.eypasoft.euframe.content.api.model.MediaKind;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ContentCardPreviewTest {

    @Test
    void gamePreviewCollectsAndResolvesOnlyReadyImageScreenshotsAlongsidePlatforms() {
        var gameData = new ContentFeedReader.GameData(
                "  Godot 4  ",
                List.of("WINDOWS", "ANDROID", "WEB"),
                List.of(101L, 102L, 103L, 104L)
        );
        Set<Long> collected = new LinkedHashSet<>();
        ContentCardPreview.collectAssetIds(gameData, collected);
        assertThat(collected).containsExactly(101L, 102L, 103L, 104L);

        MediaDeliveryPort delivery = mock(MediaDeliveryPort.class);
        when(delivery.publicUrl(any())).thenAnswer(inv -> {
            MediaAsset asset = inv.getArgument(0);
            return "/api/v1/media/" + asset.id() + "/content";
        });

        Map<Long, MediaAsset> assets = Map.of(
                101L, asset(101L, MediaKind.IMAGE, MediaAssetStatus.READY),
                102L, asset(102L, MediaKind.VIDEO, MediaAssetStatus.READY),
                103L, asset(103L, MediaKind.IMAGE, MediaAssetStatus.PROCESSING),
                104L, asset(104L, MediaKind.IMAGE, MediaAssetStatus.READY)
        );

        var view = ContentCardPreview.from(gameData, null, assets, delivery);
        assertThat(view).isInstanceOf(ContentFeedView.GamePreview.class);
        var gameView = (ContentFeedView.GamePreview) view;
        assertThat(gameView.engine()).isEqualTo("Godot 4");
        assertThat(gameView.platforms()).containsExactly("WINDOWS", "ANDROID", "WEB");
        assertThat(gameView.screenshots()).containsExactly(
                "/api/v1/media/101/content",
                "/api/v1/media/104/content"
        );
    }

    private static MediaAsset asset(long id, MediaKind kind, MediaAssetStatus status) {
        return new MediaAsset(
                id, 1L, "local", "", "key-" + id, null, "shot-" + id, kind,
                kind == MediaKind.IMAGE ? "image/png" : "video/mp4",
                1024L, null, 1280, 720, null, status, Map.of(), Instant.EPOCH, Instant.EPOCH, 0L
        );
    }
}
