package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.out.MediaUploadSessionPort;
import com.eypasoft.euframe.content.domain.model.MediaKind;
import com.eypasoft.euframe.content.domain.model.MediaUploadStatus;
import com.eypasoft.euframe.content.domain.model.UploadPurpose;
import com.eypasoft.euframe.objectstorage.ObjectReadRange;
import com.eypasoft.euframe.objectstorage.ObjectStat;
import com.eypasoft.euframe.objectstorage.ObjectStorageException;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.StorageObjectRef;
import com.eypasoft.euframe.objectstorage.UploadStrategy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import com.eypasoft.euframe.objectstorage.ProviderDescriptor;
import com.eypasoft.euframe.objectstorage.StorageCapability;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UploadedMediaMetadataInspectionTest {
    private static final long FIVE_GIB = 5L * 1024 * 1024 * 1024;
    private static final StorageObjectRef OBJECT = StorageObjectRef.ofKey("content/9/video.mp4");
    private final ObjectStorageProvider provider = mock(ObjectStorageProvider.class);

    @BeforeEach
    void remoteBoundedProvider() {
        var descriptor = mock(ProviderDescriptor.class);
        when(provider.describe()).thenReturn(descriptor);
        when(descriptor.supports(StorageCapability.BOUNDED_PREFIX_READ)).thenReturn(true);
    }

    @Test
    void fiveGibVideoDoesNotDownloadOrHashTheWholeObject() throws Exception {
        ObjectStat stat = new ObjectStat(FIVE_GIB, "video/mp4", "\"multipart-512\"", Instant.EPOCH);
        when(provider.headObject(OBJECT)).thenReturn(Optional.of(stat));
        when(provider.readObjectPrefix(OBJECT, stat, 4096)).thenReturn(Optional.of(mp4(4096)));

        var result = inspector().inspect(provider, session(FIVE_GIB, "video/mp4", MediaKind.VIDEO), OBJECT);

        assertThat(result.byteSize()).isEqualTo(FIVE_GIB);
        assertThat(result.sha256()).isNull();
        assertThat(result.metadata()).containsEntry("inspection", "provider-metadata-prefix-v1")
                .containsEntry("inspectedBytes", 4096).containsEntry("sha256Verification", "NOT_COMPUTED");
        verify(provider, never()).openObjectForInspection(any());
    }

    @Test
    void mismatchedObjectSizeIsRefusedBeforeAnyBodyRead() {
        when(provider.headObject(OBJECT)).thenReturn(Optional.of(new ObjectStat(FIVE_GIB + 1, "video/mp4", "version", Instant.EPOCH)));

        assertThatThrownBy(() -> inspector().inspect(provider, session(FIVE_GIB, "video/mp4", MediaKind.VIDEO), OBJECT))
                .isInstanceOf(BusinessException.class).hasMessageContaining("size does not match");

        verify(provider, never()).readObjectPrefix(any(), any(), anyInt());
        verify(provider, never()).openObjectForInspection(any());
    }

    @Test
    void missingObjectsDoNotFallBackToAnUnverifiedStream() {
        when(provider.headObject(OBJECT)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> inspector().inspect(provider, session(FIVE_GIB, "video/mp4", MediaKind.VIDEO), OBJECT))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("missing");
        verify(provider, never()).openObjectForInspection(any());
    }

    @Test
    void siteImagesKeepDimensionLimitsWithABoundedPrefix() {
        int limit = 4 * 1024 * 1024;
        long byteSize = 5L * 1024 * 1024;
        byte[] prefix = ByteBuffer.allocate(limit)
                .put(new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A})
                .putInt(13).put(new byte[]{'I', 'H', 'D', 'R'}).putInt(1200).putInt(800).array();
        ObjectStat stat = new ObjectStat(byteSize, "image/png", "image-etag", Instant.EPOCH);
        when(provider.headObject(OBJECT)).thenReturn(Optional.of(stat));
        when(provider.readObjectPrefix(OBJECT, stat, limit)).thenReturn(Optional.of(prefix));

        var result = inspector().inspect(provider, session(byteSize, "image/png", MediaKind.IMAGE, UploadPurpose.PUBLIC_IMAGE), OBJECT);

        assertThat(result.width()).isEqualTo(1200);
        assertThat(result.height()).isEqualTo(800);
        assertThat(result.sha256()).isNull();
        assertThat(result.metadata()).containsEntry("inspectedBytes", limit);
        verify(provider, never()).openObjectForInspection(any());

        ByteBuffer.wrap(prefix).putInt(16, 12_001);
        assertThatThrownBy(() -> inspector().inspect(provider,
                session(byteSize, "image/png", MediaKind.IMAGE, UploadPurpose.PRIVATE_IMAGE), OBJECT))
                .isInstanceOf(BusinessException.class).hasMessage("图片尺寸过大");
    }

    @Test
    void wrongSignaturesAndTruncatedPrefixesAreRefused() {
        ObjectStat stat = new ObjectStat(FIVE_GIB, "video/mp4", "version", Instant.EPOCH);
        when(provider.headObject(OBJECT)).thenReturn(Optional.of(stat));
        when(provider.readObjectPrefix(OBJECT, stat, 4096)).thenReturn(Optional.of(new byte[4096]));
        assertThatThrownBy(() -> inspector().inspect(provider, session(FIVE_GIB, "video/mp4", MediaKind.VIDEO), OBJECT))
                .isInstanceOf(BusinessException.class).hasMessageContaining("signature");

        when(provider.readObjectPrefix(OBJECT, stat, 4096)).thenReturn(Optional.of(mp4(16)));
        assertThatThrownBy(() -> inspector().inspect(provider, session(FIVE_GIB, "video/mp4", MediaKind.VIDEO), OBJECT))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("incomplete");
        verify(provider, never()).openObjectForInspection(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"image/png", "image/jpeg", "image/webp", "image/gif"})
    void zipBasedApksRenamedAsImagesFailEvenWhenObjectMetadataClaimsAnImage(String mimeType) {
        long size = 12L * 1024 * 1024;
        byte[] prefix = ByteBuffer.allocate(4096).put(new byte[]{0x50, 0x4B, 0x03, 0x04}).array();
        ObjectStat stat = new ObjectStat(size, mimeType, "version", Instant.EPOCH);
        when(provider.headObject(OBJECT)).thenReturn(Optional.of(stat));
        when(provider.readObjectPrefix(OBJECT, stat, 4096)).thenReturn(Optional.of(prefix));

        assertThatThrownBy(() -> inspector().inspect(provider, session(size, mimeType, MediaKind.IMAGE), OBJECT))
                .isInstanceOf(BusinessException.class).hasMessageContaining("signature");
        verify(provider, never()).openObjectForInspection(any());
    }

    @Test
    void aFullyReadSmallObjectRetainsItsRealDigest() throws Exception {
        byte[] content = mp4(32);
        ObjectStat stat = new ObjectStat(content.length, "video/mp4", "version", Instant.EPOCH);
        when(provider.headObject(OBJECT)).thenReturn(Optional.of(stat));
        when(provider.readObjectPrefix(OBJECT, stat, 4096)).thenReturn(Optional.of(content));

        var result = inspector().inspect(provider, session(content.length, "video/mp4", MediaKind.VIDEO), OBJECT);

        assertThat(result.sha256()).isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content)));
        assertThat(result.metadata()).containsEntry("sha256Verification", "FULL_OBJECT");
    }

    @Test
    void unsupportedPrefixReadersCannotFallBackToDownloadingTheObject() {
        byte[] content = mp4(32);
        ObjectStat stat = new ObjectStat(content.length, "video/mp4", "version", Instant.EPOCH);
        when(provider.headObject(OBJECT)).thenReturn(Optional.of(stat));
        when(provider.readObjectPrefix(OBJECT, stat, 4096)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> inspector().inspect(provider, session(content.length, "video/mp4", MediaKind.VIDEO), OBJECT))
                .isInstanceOf(BusinessException.class).hasMessageContaining("范围样本");
        verify(provider, never()).openObjectForInspection(any());
    }

    @Test
    void textIsValidatedBeyondTheFirstFourKibButWithinAFixedBudget() {
        byte[] content = "text".repeat(2048).getBytes(StandardCharsets.UTF_8);
        content[content.length - 1] = 0;
        var stat = new ObjectStat(content.length, "text/plain", "etag", Instant.EPOCH);
        when(provider.headObject(OBJECT)).thenReturn(Optional.of(stat));
        when(provider.readObjectPrefix(OBJECT, stat, 4 * 1024 * 1024)).thenReturn(Optional.of(content));
        assertThatThrownBy(() -> inspector().inspect(provider, session(content.length, "text/plain", MediaKind.DOCUMENT), OBJECT))
                .isInstanceOf(BusinessException.class).hasMessageContaining("signature");
        verify(provider, never()).openObjectForInspection(any());
    }

    @Test
    void oversizedTextNeverStartsABodyRead() {
        long size = UploadedMediaInspector.MAX_REMOTE_TEXT_BYTES + 1;
        when(provider.headObject(OBJECT)).thenReturn(Optional.of(new ObjectStat(size, "text/plain", "etag", Instant.EPOCH)));
        assertThatThrownBy(() -> inspector().inspect(provider, session(size, "text/plain", MediaKind.DOCUMENT), OBJECT))
                .isInstanceOf(BusinessException.class).hasMessageContaining("4 MiB");
        verify(provider, never()).readObjectPrefix(any(), any(), anyInt());
        verify(provider, never()).openObjectForInspection(any());
    }

    @Test
    void remoteFiveGibMp4ExtractsTrailingMoovDurationViaBoundedRangeWithoutFullDownload() {
        var descriptor = provider.describe();
        when(descriptor.supports(StorageCapability.RANGE_READ)).thenReturn(true);

        byte[] mvhd = ByteBuffer.allocate(28)
                .putInt(28).put("mvhd".getBytes(StandardCharsets.ISO_8859_1))
                .putInt(0).putInt(0).putInt(0).putInt(1000).putInt(219_000).array();
        byte[] moov = ByteBuffer.allocate(8 + mvhd.length)
                .putInt(8 + mvhd.length).put("moov".getBytes(StandardCharsets.ISO_8859_1))
                .put(mvhd).array();
        long mdatSize = FIVE_GIB - 16 - moov.length;
        long moovOffset = 16 + mdatSize;

        byte[] prefix = ByteBuffer.allocate(4096)
                .putInt(16).put("ftypisom\0\0\0\0".getBytes(StandardCharsets.ISO_8859_1))
                .putInt(1).put("mdat".getBytes(StandardCharsets.ISO_8859_1)).putLong(mdatSize)
                .array();
        ObjectStat stat = new ObjectStat(FIVE_GIB, "video/mp4", "\"etag-5g\"", Instant.EPOCH);
        when(provider.headObject(OBJECT)).thenReturn(Optional.of(stat));
        when(provider.readObjectPrefix(OBJECT, stat, 4096)).thenReturn(Optional.of(prefix));

        AtomicLong rangeBytes = new AtomicLong();
        when(provider.openObjectRange(any(), any())).thenAnswer(invocation -> {
            ObjectReadRange range = invocation.getArgument(1);
            rangeBytes.addAndGet(range.length());
            byte[] slice = new byte[(int) range.length()];
            for (int i = 0; i < slice.length; i++) {
                long pos = range.offset() + i;
                if (pos >= moovOffset && pos < moovOffset + moov.length) {
                    slice[i] = moov[(int) (pos - moovOffset)];
                }
            }
            return new ByteArrayInputStream(slice);
        });

        var result = inspector().inspect(provider, session(FIVE_GIB, "video/mp4", MediaKind.VIDEO), OBJECT);

        assertThat(result.durationMs()).isEqualTo(219_000L);
        assertThat(rangeBytes.get()).isLessThanOrEqualTo(16 * 1024);
        assertThat(result.metadata()).containsEntry("inspectedBytes", 4096);
        verify(provider, never()).openObjectForInspection(any());
    }

    @Test
    void rangeFailureDuringDurationProbeDegradesGracefullyWithoutFailingUpload() {
        var descriptor = provider.describe();
        when(descriptor.supports(StorageCapability.RANGE_READ)).thenReturn(true);

        long mdatSize = FIVE_GIB - 16 - 64;
        byte[] prefix = ByteBuffer.allocate(4096)
                .putInt(16).put("ftypisom\0\0\0\0".getBytes(StandardCharsets.ISO_8859_1))
                .putInt(1).put("mdat".getBytes(StandardCharsets.ISO_8859_1)).putLong(mdatSize)
                .array();
        ObjectStat stat = new ObjectStat(FIVE_GIB, "video/mp4", "\"etag-err\"", Instant.EPOCH);
        when(provider.headObject(OBJECT)).thenReturn(Optional.of(stat));
        when(provider.readObjectPrefix(OBJECT, stat, 4096)).thenReturn(Optional.of(prefix));
        when(provider.openObjectRange(any(), any()))
                .thenThrow(new ObjectStorageException(ObjectStorageException.ErrorKind.TRANSIENT, "simulated range outage"));

        var result = inspector().inspect(provider, session(FIVE_GIB, "video/mp4", MediaKind.VIDEO), OBJECT);

        assertThat(result.mimeType()).isEqualTo("video/mp4");
        assertThat(result.durationMs()).isNull();
        verify(provider, never()).openObjectForInspection(any());
    }

    private UploadedMediaInspector inspector() {
        return new UploadedMediaInspector();
    }

    private static byte[] mp4(int size) {
        return ByteBuffer.allocate(size).putInt(16).put("ftypisom".getBytes(StandardCharsets.US_ASCII)).array();
    }

    private static MediaUploadSessionPort.SessionView session(long size, String mimeType, MediaKind kind) {
        return session(size, mimeType, kind, UploadPurpose.WORK);
    }

    private static MediaUploadSessionPort.SessionView session(long size, String mimeType, MediaKind kind, UploadPurpose purpose) {
        Instant now = Instant.parse("2026-11-05T00:00:00Z");
        return new MediaUploadSessionPort.SessionView(UUID.randomUUID(), 9, "s3-test", "bucket", OBJECT.storageKey(),
                "file", kind, mimeType, size, now.plusSeconds(86400), UploadStrategy.DIRECT_MULTIPART,
                10L * 1024 * 1024, Math.toIntExact((size + 10 * 1024 * 1024 - 1) / (10 * 1024 * 1024)),
                "upload-id", null, now, MediaUploadStatus.COMPLETING, null, null, null, null, purpose);
    }
}
