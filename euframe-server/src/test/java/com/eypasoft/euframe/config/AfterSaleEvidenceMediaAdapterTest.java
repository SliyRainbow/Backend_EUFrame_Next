package com.eypasoft.euframe.config;

import com.eypasoft.euframe.commerce.aftersale.application.port.out.AfterSaleEvidenceMediaPort;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.api.model.MediaAssetStatus;
import com.eypasoft.euframe.content.api.model.MediaKind;
import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AfterSaleEvidenceMediaAdapterTest {

    private static final long ACTOR_ID = 42L;
    private static final long OTHER_ID = 99L;

    private MediaAssetReader reader;
    private AfterSaleEvidenceMediaAdapter adapter;

    @BeforeEach
    void setUp() {
        reader = mock(MediaAssetReader.class);
        adapter = new AfterSaleEvidenceMediaAdapter(reader);
    }

    @Test
    void acceptsOwnedReadyPrivateJpegPngAndWebpWithin15Mb() {
        MediaAsset jpeg = asset(1L, ACTOR_ID, MediaKind.IMAGE, "image/jpeg", 1024L, MediaAssetStatus.READY, false);
        MediaAsset png = asset(2L, ACTOR_ID, MediaKind.IMAGE, "image/png", 2048L, MediaAssetStatus.READY, false);
        MediaAsset webp = asset(3L, ACTOR_ID, MediaKind.IMAGE, "image/webp",
                AfterSaleEvidenceMediaPort.MAX_IMAGE_BYTES, MediaAssetStatus.READY, false);
        when(reader.findAllById(List.of(1L, 2L, 3L))).thenReturn(Map.of(1L, jpeg, 2L, png, 3L, webp));

        assertThatCode(() -> adapter.requireUsablePrivateImages(ACTOR_ID, List.of(1L, 2L, 3L)))
                .doesNotThrowAnyException();

        var metadata = adapter.findMetadataByIds(List.of(1L, 2L, 3L));
        assertThat(metadata.get(1L)).isEqualTo(new AfterSaleEvidenceMediaPort.EvidenceAssetMetadata(
                1L, "/api/v1/media/1/content", "image/jpeg", 1024L, 1200, 900));
    }

    @Test
    void rejectsWrongOwnerPublicImageOversizedUnsupportedMimeAndNotReady() {
        MediaAsset foreign = asset(10L, OTHER_ID, MediaKind.IMAGE, "image/jpeg", 1024L, MediaAssetStatus.READY, false);
        when(reader.findAllById(List.of(10L))).thenReturn(Map.of(10L, foreign));
        assertThatThrownBy(() -> adapter.requireUsablePrivateImages(ACTOR_ID, List.of(10L)))
                .isInstanceOf(BusinessException.class)
                .extracting("status", "messageKey")
                .containsExactly(403, "commerce.after_sale.evidence_forbidden");

        MediaAsset pub = asset(11L, ACTOR_ID, MediaKind.IMAGE, "image/jpeg", 1024L, MediaAssetStatus.READY, true);
        when(reader.findAllById(List.of(11L))).thenReturn(Map.of(11L, pub));
        assertThatThrownBy(() -> adapter.requireUsablePrivateImages(ACTOR_ID, List.of(11L)))
                .isInstanceOf(BusinessException.class)
                .extracting("status", "messageKey")
                .containsExactly(400, "commerce.after_sale.evidence_must_be_private");

        MediaAsset huge = asset(12L, ACTOR_ID, MediaKind.IMAGE, "image/png",
                AfterSaleEvidenceMediaPort.MAX_IMAGE_BYTES + 1, MediaAssetStatus.READY, false);
        when(reader.findAllById(List.of(12L))).thenReturn(Map.of(12L, huge));
        assertThatThrownBy(() -> adapter.requireUsablePrivateImages(ACTOR_ID, List.of(12L)))
                .isInstanceOf(BusinessException.class)
                .extracting("status", "messageKey")
                .containsExactly(400, "commerce.after_sale.evidence_too_large");

        MediaAsset gif = asset(13L, ACTOR_ID, MediaKind.IMAGE, "image/gif", 1024L, MediaAssetStatus.READY, false);
        when(reader.findAllById(List.of(13L))).thenReturn(Map.of(13L, gif));
        assertThatThrownBy(() -> adapter.requireUsablePrivateImages(ACTOR_ID, List.of(13L)))
                .isInstanceOf(BusinessException.class)
                .extracting("status", "messageKey")
                .containsExactly(400, "commerce.after_sale.evidence_unsupported_type");

        MediaAsset video = asset(14L, ACTOR_ID, MediaKind.VIDEO, "video/mp4", 1024L, MediaAssetStatus.READY, false);
        when(reader.findAllById(List.of(14L))).thenReturn(Map.of(14L, video));
        assertThatThrownBy(() -> adapter.requireUsablePrivateImages(ACTOR_ID, List.of(14L)))
                .isInstanceOf(BusinessException.class)
                .extracting("status", "messageKey")
                .containsExactly(400, "commerce.after_sale.evidence_unsupported_type");

        MediaAsset deleted = asset(15L, ACTOR_ID, MediaKind.IMAGE, "image/jpeg", 1024L, MediaAssetStatus.DELETED, false);
        when(reader.findAllById(List.of(15L))).thenReturn(Map.of(15L, deleted));
        assertThatThrownBy(() -> adapter.requireUsablePrivateImages(ACTOR_ID, List.of(15L)))
                .isInstanceOf(BusinessException.class)
                .extracting("status", "messageKey")
                .containsExactly(400, "commerce.after_sale.evidence_invalid");
    }

    private static MediaAsset asset(long id, long ownerId, MediaKind kind, String mimeType, long byteSize,
                                    MediaAssetStatus status, boolean publiclyReadable) {
        return new MediaAsset(id, ownerId, "local-default", "", "key/" + id, null, "photo.jpg",
                kind, mimeType, byteSize, "a".repeat(64), 1200, 900, null, status, Map.of(),
                Instant.EPOCH, Instant.EPOCH, 0L, publiclyReadable);
    }
}
