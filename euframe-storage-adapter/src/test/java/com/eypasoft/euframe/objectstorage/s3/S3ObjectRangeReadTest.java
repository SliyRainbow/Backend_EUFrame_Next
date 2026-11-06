package com.eypasoft.euframe.objectstorage.s3;

import com.eypasoft.euframe.objectstorage.ObjectReadRange;
import com.eypasoft.euframe.objectstorage.ObjectStat;
import com.eypasoft.euframe.objectstorage.ObjectStorageException;
import com.eypasoft.euframe.objectstorage.StorageObjectRef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.http.AbortableInputStream;
import software.amazon.awssdk.http.SdkHttpResponse;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class S3ObjectRangeReadTest {
    private static final long SIZE = 5L * 1024 * 1024 * 1024;
    private static final String ETAG = "\"v1\"";
    private static final StorageObjectRef OBJECT = StorageObjectRef.ofKey("video.mp4");
    private final ObjectReadRange range = new ObjectReadRange(SIZE - 3, 3, new ObjectStat(SIZE, "video/mp4", ETAG, null));
    private final S3Client client = mock(S3Client.class);
    private final S3CompatibleStorageProvider provider = new S3CompatibleStorageProvider("s3-test",
            new S3StorageProperties(URI.create("https://storage.example.test"), "auto", "bucket", "key", "secret",
                    Duration.ofMinutes(5), Duration.ofMinutes(5)), client, mock(S3Presigner.class));

    @Test
    void readsOnlyTheTailAndReleasesACompletelyConsumedResponseForReuse() throws Exception {
        var input = response(206, 3, range.responseHeader(), ETAG);
        try (var stream = provider.openObjectRange(OBJECT, range)) {
            assertArrayEquals(new byte[]{7, 8, 9}, stream.readAllBytes());
        }
        ArgumentCaptor<GetObjectRequest> request = ArgumentCaptor.forClass(GetObjectRequest.class);
        verify(client).getObject(request.capture());
        assertEquals(range.requestHeader(), request.getValue().range());
        assertEquals(ETAG, request.getValue().ifMatch());
        verify(input).close();
        verify(input, never()).abort();
    }

    @ParameterizedTest
    @CsvSource({"200,3", "206,4"})
    void refusesIgnoredRangeAndWrongLengthBeforeReading(int status, long length) throws Exception {
        var input = response(status, length, range.responseHeader(), ETAG);
        assertThrows(ObjectStorageException.class, () -> provider.openObjectRange(OBJECT, range));
        verify(input).abort();
        verify(input, never()).read(any(byte[].class), anyInt(), anyInt());
    }

    @Test
    void refusesChangedObjectsAndIncorrectOffsets() {
        var changed = response(206, 3, range.responseHeader(), "\"v2\"");
        assertThrows(ObjectStorageException.class, () -> provider.openObjectRange(OBJECT, range));
        verify(changed).abort();
        var misplaced = response(206, 3, "bytes 0-2/" + SIZE, ETAG);
        assertThrows(ObjectStorageException.class, () -> provider.openObjectRange(OBJECT, range));
        verify(misplaced).abort();
    }

    @Test
    void earlyCloseAbortsBothRangeAndFullObjectWithoutDraining() throws Exception {
        var partial = response(206, 3, range.responseHeader(), ETAG);
        try (var stream = provider.openObjectRange(OBJECT, range)) { assertEquals(7, stream.read()); }
        verify(partial).abort();
        verify(partial, never()).close();
        var full = response(200, SIZE, null, ETAG);
        try (var stream = provider.openObjectForInspection(OBJECT)) { assertEquals(7, stream.read()); }
        verify(full).abort();
        verify(full, never()).close();
    }

    private ResponseInputStream<GetObjectResponse> response(int status, long length, String contentRange, String etag) {
        GetObjectResponse.Builder builder = GetObjectResponse.builder().contentLength(length).contentRange(contentRange).eTag(etag);
        builder.sdkHttpResponse(SdkHttpResponse.builder().statusCode(status).build());
        var input = spy(new ResponseInputStream<>(builder.build(),
                AbortableInputStream.create(new ByteArrayInputStream(new byte[]{7, 8, 9}))));
        when(client.getObject(any(GetObjectRequest.class))).thenReturn(input);
        return input;
    }
}
