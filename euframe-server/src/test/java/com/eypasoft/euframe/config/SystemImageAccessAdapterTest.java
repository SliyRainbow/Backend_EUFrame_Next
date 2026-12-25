package com.eypasoft.euframe.config;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.api.model.MediaAssetStatus;
import com.eypasoft.euframe.content.api.model.MediaKind;
import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SystemImageAccessAdapterTest {

    private final MediaAssetReader assets = mock(MediaAssetReader.class);
    private final SystemImageAccessAdapter adapter = new SystemImageAccessAdapter(assets);

    @Test
    void acceptsOwnedOrRetainedReadyImagesAndRejectsForeignOrNonImageAssets() {
        when(assets.findAllById(Set.of(11L, 12L))).thenReturn(Map.of(
                11L, asset(11, 100, MediaKind.IMAGE, MediaAssetStatus.READY),
                12L, asset(12, 200, MediaKind.IMAGE, MediaAssetStatus.READY)
        ));

        assertThatCode(() -> adapter.requireUsableImages(100, Set.of(11L, 12L), Set.of(12L)))
                .doesNotThrowAnyException();
        verify(assets).findAllById(Set.of(11L, 12L));

        assertThatThrownBy(() -> adapter.requireUsableImages(100, Set.of(11L, 12L), Set.of()))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(403);
                    assertThat(ex.getMessageKey()).isEqualTo("system.config.image_forbidden");
                });

        when(assets.findAllById(Set.of(15L))).thenReturn(Map.of(
                15L, asset(15, 100, MediaKind.VIDEO, MediaAssetStatus.READY)
        ));
        assertThatThrownBy(() -> adapter.requireUsableImages(100, Set.of(15L), Set.of()))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(400);
                    assertThat(ex.getMessageKey()).isEqualTo("system.config.image_invalid");
                });
    }

    private static MediaAsset asset(long id, long owner, MediaKind kind, MediaAssetStatus status) {
        return new MediaAsset(id, owner, "local", "", "site.png", null, "site.png", kind, "image/png", 256,
                null, 512, 512, null, status, Map.of(), Instant.EPOCH, Instant.EPOCH, 0);
    }
}
