package com.eypasoft.euframe.objectstorage.local;

import com.eypasoft.euframe.objectstorage.CompletedObject;
import com.eypasoft.euframe.objectstorage.InitiateUploadCommand;
import com.eypasoft.euframe.objectstorage.InitiatedUpload;
import com.eypasoft.euframe.objectstorage.ObjectStorageException;
import com.eypasoft.euframe.objectstorage.StorageObjectRef;
import com.eypasoft.euframe.objectstorage.StoredPart;
import com.eypasoft.euframe.objectstorage.UploadContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocalDiskStorageProviderTest {

    private static final long MIB = 1024L * 1024;

    @TempDir
    Path root;

    private LocalDiskStorageProvider provider;

    @BeforeEach
    void setUp() {
        provider = new LocalDiskStorageProvider("local", root);
    }

    @Test
    void completesSinglePartAndIsIdempotent() throws Exception {
        byte[] content = bytes(17, 31);
        UploadContext upload = initiate("single/file.bin", content.length);

        provider.uploadProxyPart(upload, 1, content.length, new ByteArrayInputStream(content));
        CompletedObject completed = provider.completeUpload(upload);

        assertEquals(content.length, completed.byteSize());
        assertEquals(content.length, provider.headObject(completed.object()).orElseThrow().byteSize());
        try (var input = provider.openObjectForInspection(completed.object())) {
            assertArrayEquals(content, input.readAllBytes());
        }
        assertEquals(completed, provider.completeUpload(upload));
    }

    @Test
    void retryCannotReplaceAnAlreadyPublishedObjectEvenWhenStagingStillExists() throws Exception {
        byte[] original = bytes(17, 1);
        byte[] delayed = bytes(17, 2);
        UploadContext upload = initiate("retry/file.bin", original.length);
        provider.uploadProxyPart(upload, 1, delayed.length, new ByteArrayInputStream(delayed));
        Path published = provider.resolveForRead(upload.storageKey());
        Files.createDirectories(published.getParent());
        Files.write(published, original);
        provider.completeUpload(upload);
        assertArrayEquals(original, Files.readAllBytes(published));
    }

    @Test
    void supportsMultipartResumeListingAndOrderedAssembly() throws Exception {
        long size = 9 * MIB + 17;
        UploadContext upload = initiate("multi/file.bin", size);
        byte[] first = bytes(Math.toIntExact(upload.expectedPartLength(1)), 1);
        byte[] second = bytes(Math.toIntExact(upload.expectedPartLength(2)), 2);

        provider.uploadProxyPart(upload, 2, second.length, new ByteArrayInputStream(second));
        List<StoredPart> resumed = provider.listParts(upload);
        assertEquals(List.of(2), resumed.stream().map(StoredPart::partNumber).toList());

        provider.uploadProxyPart(upload, 1, first.length, new ByteArrayInputStream(first));
        assertEquals(List.of(1, 2), provider.listParts(upload).stream().map(StoredPart::partNumber).toList());
        provider.completeUpload(upload);

        byte[] expected = new byte[first.length + second.length];
        System.arraycopy(first, 0, expected, 0, first.length);
        System.arraycopy(second, 0, expected, first.length, second.length);
        assertArrayEquals(expected, Files.readAllBytes(provider.resolveForRead(upload.storageKey())));
    }

    @Test
    void rejectsDeclaredAndActualPartSizeMismatchesWithoutPublishingPart() {
        UploadContext upload = initiate("bad/file.bin", 10);

        assertKind(ObjectStorageException.ErrorKind.PARTS_INCONSISTENT,
                () -> provider.uploadProxyPart(upload, 1, 9, new ByteArrayInputStream(new byte[9])));
        assertKind(ObjectStorageException.ErrorKind.PARTS_INCONSISTENT,
                () -> provider.uploadProxyPart(upload, 1, 10, new ByteArrayInputStream(new byte[9])));
        assertTrue(provider.listParts(upload).isEmpty());
        assertKind(ObjectStorageException.ErrorKind.PARTS_INCONSISTENT,
                () -> provider.uploadProxyPart(upload, 1, 10, new ByteArrayInputStream(new byte[11])));
        assertTrue(provider.listParts(upload).isEmpty());
    }

    @Test
    void abortIsIdempotentAndPreventsCompletion() {
        UploadContext upload = initiate("aborted/file.bin", 5);
        provider.uploadProxyPart(upload, 1, 5, new ByteArrayInputStream(new byte[5]));

        provider.abortUpload(upload);
        provider.abortUpload(upload);

        assertKind(ObjectStorageException.ErrorKind.UPLOAD_NOT_FOUND, () -> provider.listParts(upload));
        assertKind(ObjectStorageException.ErrorKind.UPLOAD_NOT_FOUND, () -> provider.completeUpload(upload));
        assertFalse(provider.headObject(StorageObjectRef.ofKey(upload.storageKey())).isPresent());
    }

    @Test
    void blocksTraversalAcrossAllFilesystemOperations() {
        Path outside = root.getParent().resolve("outside-" + root.getFileName());
        StorageObjectRef escaped = StorageObjectRef.ofKey("../" + outside.getFileName());

        assertThrows(SecurityException.class,
                () -> provider.initiateUpload(command(escaped.storageKey(), 1)));
        assertThrows(SecurityException.class, () -> provider.headObject(escaped));
        assertThrows(SecurityException.class, () -> provider.openObjectForInspection(escaped));
        assertThrows(SecurityException.class, () -> provider.deleteObject(escaped));
        assertThrows(SecurityException.class, () -> provider.resolveForRead(escaped.storageKey()));
    }

    private UploadContext initiate(String key, long size) {
        InitiatedUpload initiated = provider.initiateUpload(command(key, size));
        return new UploadContext(
                key,
                initiated.providerUploadId(),
                size,
                "application/octet-stream",
                initiated.layout().partSize(),
                initiated.layout().totalParts());
    }

    private static InitiateUploadCommand command(String key, long size) {
        return new InitiateUploadCommand(key, size, "application/octet-stream", "file.bin");
    }

    private static byte[] bytes(int size, int seed) {
        byte[] content = new byte[size];
        for (int i = 0; i < size; i++) content[i] = (byte) (i * 31 + seed);
        return content;
    }

    private static void assertKind(ObjectStorageException.ErrorKind kind, Runnable operation) {
        ObjectStorageException exception = assertThrows(ObjectStorageException.class, operation::run);
        assertEquals(kind, exception.kind());
    }
}
