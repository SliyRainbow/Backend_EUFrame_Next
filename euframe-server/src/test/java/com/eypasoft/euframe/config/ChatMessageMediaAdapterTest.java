package com.eypasoft.euframe.config;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.api.model.MediaAssetStatus;
import com.eypasoft.euframe.content.api.model.MediaKind;
import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.message.chat.application.port.out.ChatMessageMediaPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ChatMessageMediaAdapterTest {

    private static final long ACTOR_ID = 42L;
    private static final long OTHER_ID = 99L;

    private MediaAssetReader reader;
    private ChatMessageMediaAdapter adapter;

    @BeforeEach
    void setUp() {
        reader = mock(MediaAssetReader.class);
        adapter = new ChatMessageMediaAdapter(reader);
    }

    @Test
    void acceptsOwnedReadyPrivateJpegPngAndWebpWithin15Mb() {
        when(reader.findById(1L)).thenReturn(Optional.of(
                asset(1L, ACTOR_ID, MediaKind.IMAGE, "image/jpeg", 1024L, MediaAssetStatus.READY, false)));
        when(reader.findById(2L)).thenReturn(Optional.of(
                asset(2L, ACTOR_ID, MediaKind.IMAGE, "image/png", 2048L, MediaAssetStatus.READY, false)));
        when(reader.findById(3L)).thenReturn(Optional.of(
                asset(3L, ACTOR_ID, MediaKind.IMAGE, "image/webp",
                        ChatMessageMediaPort.MAX_IMAGE_BYTES, MediaAssetStatus.READY, false)));

        assertThatCode(() -> adapter.requireUsablePrivateImage(ACTOR_ID, 1L)).doesNotThrowAnyException();
        assertThatCode(() -> adapter.requireUsablePrivateImage(ACTOR_ID, 2L)).doesNotThrowAnyException();
        assertThatCode(() -> adapter.requireUsablePrivateImage(ACTOR_ID, 3L)).doesNotThrowAnyException();
    }

    @Test
    void rejectsWrongOwnerPublicImageOversizedUnsupportedMimeAndNotReady() {
        when(reader.findById(10L)).thenReturn(Optional.of(
                asset(10L, OTHER_ID, MediaKind.IMAGE, "image/jpeg", 1024L, MediaAssetStatus.READY, false)));
        assertThatThrownBy(() -> adapter.requireUsablePrivateImage(ACTOR_ID, 10L))
                .isInstanceOf(BusinessException.class)
                .extracting("status", "messageKey")
                .containsExactly(403, "message.media_forbidden");

        when(reader.findById(11L)).thenReturn(Optional.of(
                asset(11L, ACTOR_ID, MediaKind.IMAGE, "image/jpeg", 1024L, MediaAssetStatus.READY, true)));
        assertThatThrownBy(() -> adapter.requireUsablePrivateImage(ACTOR_ID, 11L))
                .isInstanceOf(BusinessException.class)
                .extracting("status", "messageKey")
                .containsExactly(400, "message.media_must_be_private");

        when(reader.findById(12L)).thenReturn(Optional.of(
                asset(12L, ACTOR_ID, MediaKind.IMAGE, "image/png",
                        ChatMessageMediaPort.MAX_IMAGE_BYTES + 1, MediaAssetStatus.READY, false)));
        assertThatThrownBy(() -> adapter.requireUsablePrivateImage(ACTOR_ID, 12L))
                .isInstanceOf(BusinessException.class)
                .extracting("status", "messageKey")
                .containsExactly(400, "message.media_too_large");

        when(reader.findById(13L)).thenReturn(Optional.of(
                asset(13L, ACTOR_ID, MediaKind.IMAGE, "image/gif", 1024L, MediaAssetStatus.READY, false)));
        assertThatThrownBy(() -> adapter.requireUsablePrivateImage(ACTOR_ID, 13L))
                .isInstanceOf(BusinessException.class)
                .extracting("status", "messageKey")
                .containsExactly(400, "message.media_unsupported_type");

        when(reader.findById(14L)).thenReturn(Optional.of(
                asset(14L, ACTOR_ID, MediaKind.VIDEO, "video/mp4", 1024L, MediaAssetStatus.READY, false)));
        assertThatThrownBy(() -> adapter.requireUsablePrivateImage(ACTOR_ID, 14L))
                .isInstanceOf(BusinessException.class)
                .extracting("status", "messageKey")
                .containsExactly(400, "message.media_unsupported_type");

        when(reader.findById(15L)).thenReturn(Optional.of(
                asset(15L, ACTOR_ID, MediaKind.IMAGE, "image/jpeg", 1024L, MediaAssetStatus.DELETED, false)));
        assertThatThrownBy(() -> adapter.requireUsablePrivateImage(ACTOR_ID, 15L))
                .isInstanceOf(BusinessException.class)
                .extracting("status", "messageKey")
                .containsExactly(400, "message.media_invalid");
    }

    private static MediaAsset asset(long id, long ownerId, MediaKind kind, String mimeType, long byteSize,
                                    MediaAssetStatus status, boolean publiclyReadable) {
        return new MediaAsset(id, ownerId, "local-default", "", "key/" + id, null, "photo.jpg",
                kind, mimeType, byteSize, "a".repeat(64), 1200, 900, null, status, Map.of(),
                Instant.EPOCH, Instant.EPOCH, 0L, publiclyReadable);
    }
}
