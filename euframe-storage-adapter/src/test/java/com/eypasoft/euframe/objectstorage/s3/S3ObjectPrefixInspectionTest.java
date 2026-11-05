package com.eypasoft.euframe.objectstorage.s3;

import com.eypasoft.euframe.objectstorage.ObjectStat;
import com.eypasoft.euframe.objectstorage.ObjectStorageException;
import com.eypasoft.euframe.objectstorage.StorageObjectRef;
import org.junit.jupiter.api.Test;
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
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class S3ObjectPrefixInspectionTest {
    private static final long FIVE_GIB = 5L * 1024 * 1024 * 1024;
    private static final String ETAG = "\"object-version-512\"";
    private final S3Client client = mock(S3Client.class);
    private final S3CompatibleStorageProvider provider = new S3CompatibleStorageProvider("s3-test",
            new S3StorageProperties(URI.create("https://storage.example.test"), "auto", "bucket", "test-key", "test-secret",
                    Duration.ofMinutes(5), Duration.ofMinutes(5)), client, mock(S3Presigner.class));
    private final ObjectStat stat = new ObjectStat(FIVE_GIB, "video/mp4", ETAG, Instant.EPOCH);

    @Test
    void fiveGibObjectUsesAConditionalFourKibRange() {
        byte[] prefix = new byte[4096];
        response(206, 4096, "bytes 0-4095/" + FIVE_GIB, ETAG, prefix);

        byte[] actual = provider.readObjectPrefix(StorageObjectRef.ofKey("video.mp4"), stat, 4096).orElseThrow();

        assertArrayEquals(prefix, actual);
        ArgumentCaptor<GetObjectRequest> request = ArgumentCaptor.forClass(GetObjectRequest.class);
        verify(client).getObject(request.capture());
        assertEquals("bytes=0-4095", request.getValue().range());
        assertEquals(ETAG, request.getValue().ifMatch());
    }

    @Test
    void ignoredRangeIsAbortedWithoutReadingTheObjectBody() throws Exception {
        var input = response(200, FIVE_GIB, null, ETAG, new byte[4096]);

        assertThrows(ObjectStorageException.class,
                () -> provider.readObjectPrefix(StorageObjectRef.ofKey("video.mp4"), stat, 4096));

        verify(input).abort();
        verify(input, org.mockito.Mockito.never()).readNBytes(org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    void mismatchedRangeTotalsAndChangedObjectsAreRefused() {
        var incorrectTotal = response(206, 4096, "bytes 0-4095/" + (FIVE_GIB + 1), ETAG, new byte[4096]);
        assertThrows(ObjectStorageException.class,
                () -> provider.readObjectPrefix(StorageObjectRef.ofKey("video.mp4"), stat, 4096));
        verify(incorrectTotal).abort();

        var changed = response(206, 4096, "bytes 0-4095/" + FIVE_GIB, "\"replacement\"", new byte[4096]);
        assertThrows(ObjectStorageException.class,
                () -> provider.readObjectPrefix(StorageObjectRef.ofKey("video.mp4"), stat, 4096));
        verify(changed).abort();
    }

    @Test
    void shortBodiesAreAbortedInsteadOfBeingAccepted() {
        var input = response(206, 4096, "bytes 0-4095/" + FIVE_GIB, ETAG, new byte[15]);

        assertThrows(ObjectStorageException.class,
                () -> provider.readObjectPrefix(StorageObjectRef.ofKey("video.mp4"), stat, 4096));

        verify(input).abort();
    }

    @Test
    void inspectionCannotRequestAnUnboundedBuffer() {
        assertThrows(IllegalArgumentException.class,
                () -> provider.readObjectPrefix(StorageObjectRef.ofKey("video.mp4"), stat, Integer.MAX_VALUE));
        assertThrows(IllegalArgumentException.class,
                () -> provider.readObjectPrefix(StorageObjectRef.ofKey("video.mp4"), stat, 0));
        org.mockito.Mockito.verifyNoInteractions(client);
    }

    private ResponseInputStream<GetObjectResponse> response(int status, long size, String range, String etag, byte[] body) {
        GetObjectResponse.Builder builder = GetObjectResponse.builder().contentLength(size).contentRange(range).eTag(etag);
        builder.sdkHttpResponse(SdkHttpResponse.builder().statusCode(status).build());
        GetObjectResponse metadata = builder.build();
        ResponseInputStream<GetObjectResponse> input = spy(new ResponseInputStream<>(metadata,
                AbortableInputStream.create(new ByteArrayInputStream(body))));
        when(client.getObject(any(GetObjectRequest.class))).thenReturn(input);
        return input;
    }
}
