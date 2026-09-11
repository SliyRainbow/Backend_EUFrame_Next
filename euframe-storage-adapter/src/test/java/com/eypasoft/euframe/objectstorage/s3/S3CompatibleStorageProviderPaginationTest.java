package com.eypasoft.euframe.objectstorage.s3;

import com.eypasoft.euframe.objectstorage.StoredPart;
import com.eypasoft.euframe.objectstorage.UploadContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ListPartsRequest;
import software.amazon.awssdk.services.s3.model.ListPartsResponse;
import software.amazon.awssdk.services.s3.model.Part;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.net.URI;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class S3CompatibleStorageProviderPaginationTest {

    @Test
    void listPartsFollowsEveryPaginationMarker() {
        S3Client client = mock(S3Client.class);
        S3Presigner presigner = mock(S3Presigner.class);
        when(client.listParts(any(ListPartsRequest.class)))
                .thenReturn(ListPartsResponse.builder()
                        .isTruncated(true)
                        .nextPartNumberMarker(1)
                        .parts(Part.builder().partNumber(1).size(5L).eTag("one").build())
                        .build())
                .thenReturn(ListPartsResponse.builder()
                        .isTruncated(true)
                        .nextPartNumberMarker(2)
                        .parts(Part.builder().partNumber(2).size(5L).eTag("two").build())
                        .build())
                .thenReturn(ListPartsResponse.builder()
                        .isTruncated(false)
                        .parts(Part.builder().partNumber(3).size(1L).eTag("three").build())
                        .build());
        S3CompatibleStorageProvider provider = new S3CompatibleStorageProvider(
                "mock",
                new S3StorageProperties(
                        URI.create("http://127.0.0.1:9000"), "us-east-1", "bucket", "key", "secret",
                        Duration.ofMinutes(5), Duration.ofMinutes(5)),
                client,
                presigner);
        UploadContext upload = new UploadContext(
                "objects/file.bin", "upload-id", 11, "application/octet-stream", 5, 3);

        List<StoredPart> parts = provider.listParts(upload);

        assertEquals(List.of(1, 2, 3), parts.stream().map(StoredPart::partNumber).toList());
        ArgumentCaptor<ListPartsRequest> requests = ArgumentCaptor.forClass(ListPartsRequest.class);
        verify(client, org.mockito.Mockito.times(3)).listParts(requests.capture());
        assertEquals(java.util.Arrays.asList(null, 1, 2), requests.getAllValues().stream()
                .map(ListPartsRequest::partNumberMarker)
                .toList());
    }
}
