package com.eypasoft.euframe.config;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.content.domain.model.MediaAssetStatus;
import com.eypasoft.euframe.content.domain.model.MediaKind;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;

class ProductImageAccessAdapterTest {
    private final MediaAssetReader assets = mock(MediaAssetReader.class);
    private final ProductImageAccessAdapter adapter = new ProductImageAccessAdapter(assets);

    @Test
    void validatesOwnershipStateAndKindInOneBatch() {
        when(assets.findAllById(Set.of(1L, 2L))).thenReturn(Map.of(1L, asset(1, 10, MediaKind.IMAGE, MediaAssetStatus.READY),
                2L, asset(2, 20, MediaKind.IMAGE, MediaAssetStatus.READY)));
        assertThatCode(() -> adapter.requireUsable(10, Set.of(1L, 2L), Set.of(2L))).doesNotThrowAnyException();
        verify(assets).findAllById(Set.of(1L, 2L));
        assertThatThrownBy(() -> adapter.requireUsable(10, Set.of(1L, 2L), Set.of())).isInstanceOfSatisfying(BusinessException.class,
                e -> org.assertj.core.api.Assertions.assertThat(e.getStatus()).isEqualTo(403));
        for (var invalid : new MediaAsset[] { asset(1, 10, MediaKind.VIDEO, MediaAssetStatus.READY),
                asset(1, 10, MediaKind.IMAGE, MediaAssetStatus.DELETED) }) {
            when(assets.findAllById(Set.of(1L))).thenReturn(Map.of(1L, invalid));
            assertThatThrownBy(() -> adapter.requireUsable(10, Set.of(1L), Set.of(1L))).isInstanceOf(BusinessException.class);
        }
        when(assets.findAllById(Set.of(1L))).thenReturn(Map.of());
        assertThatThrownBy(() -> adapter.requireUsable(10, Set.of(1L), Set.of())).isInstanceOf(BusinessException.class);
    }

    @Test
    void validatesShowcaseVideoKindReadinessAndOwnership() {
        when(assets.findAllById(Set.of(8L, 9L))).thenReturn(Map.of(
                8L, asset(8, 10, MediaKind.VIDEO, MediaAssetStatus.READY),
                9L, asset(9, 20, MediaKind.VIDEO, MediaAssetStatus.READY)));
        assertThatCode(() -> adapter.requireUsableVideos(10, Set.of(8L, 9L), Set.of(9L)))
                .doesNotThrowAnyException();

        assertThatThrownBy(() -> adapter.requireUsableVideos(10, Set.of(8L, 9L), Set.of()))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    org.assertj.core.api.Assertions.assertThat(e.getStatus()).isEqualTo(403);
                    org.assertj.core.api.Assertions.assertThat(e.getMessageKey())
                            .isEqualTo("commerce.product.video_forbidden");
                });

        for (var invalid : new MediaAsset[] {
                asset(8, 10, MediaKind.IMAGE, MediaAssetStatus.READY),
                asset(8, 10, MediaKind.VIDEO, MediaAssetStatus.DELETED) }) {
            when(assets.findAllById(Set.of(8L))).thenReturn(Map.of(8L, invalid));
            assertThatThrownBy(() -> adapter.requireUsableVideos(10, Set.of(8L), Set.of(8L)))
                    .isInstanceOfSatisfying(BusinessException.class, e ->
                            org.assertj.core.api.Assertions.assertThat(e.getMessageKey())
                                    .isEqualTo("commerce.product.video_invalid"));
        }
    }

    private MediaAsset asset(long id, long owner, MediaKind kind, MediaAssetStatus status) {
        return new MediaAsset(id, owner, "local", "", "image.png", null, "image.png", kind, "image/png", 128,
                null, 800, 600, null, status, Map.of(), Instant.EPOCH, Instant.EPOCH, 0);
    }
}
