package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.out.MediaUploadSessionPort;
import com.eypasoft.euframe.content.domain.model.MediaKind;
import com.eypasoft.euframe.content.domain.model.MediaUploadStatus;
import com.eypasoft.euframe.content.domain.model.UploadPurpose;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.ProviderDescriptor;
import com.eypasoft.euframe.objectstorage.StorageCapability;
import com.eypasoft.euframe.objectstorage.ObjectStat;
import com.eypasoft.euframe.objectstorage.StorageObjectRef;
import com.eypasoft.euframe.objectstorage.UploadStrategy;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class UploadedMediaInspectorTest {

    @Test
    void siteImagesRecordTheirSizeAndRefuseOversizedPictures() {
        var stored = inspect(png(1200, 800), UploadPurpose.PUBLIC_IMAGE);
        assertThat(stored.width()).isEqualTo(1200);
        assertThat(stored.height()).isEqualTo(800);

        // 单边超 12000 像素、总数超 4000 万像素的站内小图会拖垮看它的浏览器
        assertThatThrownBy(() -> inspect(png(12_001, 10), UploadPurpose.PRIVATE_IMAGE))
                .isInstanceOf(BusinessException.class).hasMessage("图片尺寸过大");
        assertThatThrownBy(() -> inspect(png(8_000, 6_000), UploadPurpose.PUBLIC_IMAGE))
                .isInstanceOf(BusinessException.class).hasMessage("图片尺寸过大");
    }

    @Test
    void workImagesKeepTheirOwnRules() {
        // 长条漫画这类作品图本来就很长：作品素材不受站内小图的尺寸上限约束
        var stored = inspect(png(800, 30_000), UploadPurpose.WORK);
        assertThat(stored.width()).isNull();
        assertThat(stored.mimeType()).isEqualTo("image/png");
    }

    @Test
    void localAudioUploadExtractsDurationFromStreamPrefix() {
        long packed = ((44_100L & 0xFFFFFL) << 44) | (1L << 41) | (15L << 36) | ((44_100L * 180L) & 0xFFFFFFFFFL);
        byte[] flac = ByteBuffer.allocate(64)
                .put(new byte[]{'f', 'L', 'a', 'C', (byte) 0x80, 0, 0, 34})
                .position(18)
                .putLong(packed)
                .array();
        ObjectStorageProvider provider = mock(ObjectStorageProvider.class);
        var descriptor = mock(ProviderDescriptor.class);
        when(provider.describe()).thenReturn(descriptor);
        when(descriptor.supports(StorageCapability.LOCAL_BYTES)).thenReturn(true);
        StorageObjectRef object = StorageObjectRef.ofKey("content/9/2026/10/13/track.flac");
        when(provider.headObject(object)).thenReturn(Optional.of(new ObjectStat(flac.length, "audio/flac", "etag", Instant.EPOCH)));
        when(provider.openObjectForInspection(any())).thenAnswer(invocation -> new ByteArrayInputStream(flac));

        Instant now = Instant.parse("2026-10-13T00:00:00Z");
        var session = new MediaUploadSessionPort.SessionView(
                UUID.randomUUID(), 9, "local", "", object.storageKey(), "track.flac", MediaKind.AUDIO,
                "audio/flac", flac.length, now.plusSeconds(3600), UploadStrategy.PROXY_MULTIPART, (long) flac.length, 1, "upload-2",
                null, now, MediaUploadStatus.COMPLETING, null, null, null, null, UploadPurpose.WORK);

        var stored = new UploadedMediaInspector().inspect(provider, session, object);
        assertThat(stored.mimeType()).isEqualTo("audio/flac");
        assertThat(stored.durationMs()).isEqualTo(180_000L);
    }

    private MediaUploadSessionPort.StoredMediaObject inspect(byte[] content, UploadPurpose purpose) {
        ObjectStorageProvider provider = mock(ObjectStorageProvider.class);
        var descriptor = mock(ProviderDescriptor.class);
        when(provider.describe()).thenReturn(descriptor);
        when(descriptor.supports(StorageCapability.LOCAL_BYTES)).thenReturn(true);
        StorageObjectRef object = StorageObjectRef.ofKey("content/9/2026/10/13/a.png");
        when(provider.headObject(object)).thenReturn(Optional.of(new ObjectStat(content.length, "image/png", "etag", Instant.EPOCH)));
        when(provider.openObjectForInspection(any())).thenAnswer(invocation -> new ByteArrayInputStream(content));
        UploadedMediaInspector inspector = new UploadedMediaInspector();
        return inspector.inspect(provider, session(content.length, purpose), object);
    }

    private static MediaUploadSessionPort.SessionView session(long size, UploadPurpose purpose) {
        Instant now = Instant.parse("2026-10-13T00:00:00Z");
        return new MediaUploadSessionPort.SessionView(
                UUID.randomUUID(), 9, "local", "", "content/9/2026/10/13/a.png", "a.png", MediaKind.IMAGE,
                "image/png", size, now.plusSeconds(3600), UploadStrategy.PROXY_MULTIPART, size, 1, "upload-1",
                null, now, MediaUploadStatus.COMPLETING, null, null, null, null, purpose);
    }

    /** 只有文件头的 PNG：签名 + IHDR（宽高在第 16、20 字节）。 */
    private static byte[] png(int width, int height) {
        return ByteBuffer.allocate(33)
                .put(new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A})
                .putInt(13).put(new byte[]{'I', 'H', 'D', 'R'})
                .putInt(width).putInt(height)
                .put(new byte[]{8, 6, 0, 0, 0})
                .putInt(0)
                .array();
    }
}
