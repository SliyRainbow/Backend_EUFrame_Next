package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.out.MediaMalwareScanner;
import com.eypasoft.euframe.content.application.port.out.MediaUploadSessionPort;
import com.eypasoft.euframe.content.domain.model.MediaKind;
import com.eypasoft.euframe.content.domain.model.MediaUploadStatus;
import com.eypasoft.euframe.content.domain.model.UploadPurpose;
import com.eypasoft.euframe.objectstorage.ObjectStat;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.StorageObjectRef;
import com.eypasoft.euframe.objectstorage.UploadStrategy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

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
    @TempDir
    Path temporary;
    private final ObjectStorageProvider provider = mock(ObjectStorageProvider.class);

    @Test
    void fiveGibVideoDoesNotDownloadOrHashTheWholeObject() throws Exception {
        ObjectStat stat = new ObjectStat(FIVE_GIB, "video/mp4", "\"multipart-512\"", Instant.EPOCH);
        when(provider.headObject(OBJECT)).thenReturn(Optional.of(stat));
        when(provider.readObjectPrefix(OBJECT, stat, 4096)).thenReturn(Optional.of(mp4(4096)));

        var result = inspector().inspect(provider, session(FIVE_GIB, "video/mp4", MediaKind.VIDEO), OBJECT);

        assertThat(result.byteSize()).isEqualTo(FIVE_GIB);
        assertThat(result.sha256()).isNull();
        assertThat(result.metadata()).containsEntry("inspection", "provider-metadata-prefix-v1")
                .containsEntry("inspectedBytes", 4096).containsEntry("sha256Verification", "NOT_COMPUTED")
                .containsEntry("malwareScanStatus", "NOT_SCANNED");
        verify(provider, never()).openObjectForInspection(any());
        try (var paths = Files.list(temporary)) {
            assertThat(paths).isEmpty();
        }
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
    void metadataModeCannotPretendToRunAFullContentScanner() {
        MediaMalwareScanner scanner = mock(MediaMalwareScanner.class);
        when(scanner.requiresFullContent()).thenReturn(true);

        assertThatThrownBy(() -> new UploadedMediaInspector(scanner, temporary.toString(), "metadata"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("disabled");
    }

    @Test
    void unsupportedPrefixReadersKeepTheOriginalFullInspection() {
        byte[] content = mp4(32);
        ObjectStat stat = new ObjectStat(content.length, "video/mp4", "version", Instant.EPOCH);
        when(provider.headObject(OBJECT)).thenReturn(Optional.of(stat));
        when(provider.readObjectPrefix(OBJECT, stat, 4096)).thenReturn(Optional.empty());
        when(provider.openObjectForInspection(OBJECT)).thenReturn(new ByteArrayInputStream(content));

        var result = inspector().inspect(provider, session(content.length, "video/mp4", MediaKind.VIDEO), OBJECT);

        assertThat(result.sha256()).isNotNull();
        assertThat(result.metadata()).containsEntry("inspection", "provider-stream-signature-v1");
    }

    @Test
    void textIsStillValidatedBeyondTheFirstFourKib() {
        byte[] content = "text".repeat(2048).getBytes(StandardCharsets.UTF_8);
        content[content.length - 1] = 0;
        when(provider.openObjectForInspection(OBJECT)).thenReturn(new ByteArrayInputStream(content));

        assertThatThrownBy(() -> inspector().inspect(provider, session(content.length, "text/plain", MediaKind.DOCUMENT), OBJECT))
                .isInstanceOf(BusinessException.class).hasMessageContaining("signature");

        verify(provider, never()).readObjectPrefix(any(), any(), anyInt());
    }

    private UploadedMediaInspector inspector() {
        return new UploadedMediaInspector(MediaMalwareScanner.disabled(), temporary.toString(), "metadata");
    }

    private static byte[] mp4(int size) {
        return ByteBuffer.allocate(size).putInt(16).put("ftypisom".getBytes(StandardCharsets.US_ASCII)).array();
    }

    private static MediaUploadSessionPort.SessionView session(long size, String mimeType, MediaKind kind) {
        Instant now = Instant.parse("2026-11-05T00:00:00Z");
        return new MediaUploadSessionPort.SessionView(UUID.randomUUID(), 9, "s3-test", "bucket", OBJECT.storageKey(),
                "file", kind, mimeType, size, now.plusSeconds(86400), UploadStrategy.DIRECT_MULTIPART,
                10L * 1024 * 1024, Math.toIntExact((size + 10 * 1024 * 1024 - 1) / (10 * 1024 * 1024)),
                "upload-id", null, now, MediaUploadStatus.COMPLETING, null, null, null, null, UploadPurpose.WORK);
    }
}
