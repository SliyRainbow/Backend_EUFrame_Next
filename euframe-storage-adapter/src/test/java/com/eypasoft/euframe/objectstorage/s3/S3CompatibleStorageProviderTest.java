package com.eypasoft.euframe.objectstorage.s3;

import com.eypasoft.euframe.objectstorage.CompletedObject;
import com.eypasoft.euframe.objectstorage.InitiateUploadCommand;
import com.eypasoft.euframe.objectstorage.InitiatedUpload;
import com.eypasoft.euframe.objectstorage.ObjectStorageException;
import com.eypasoft.euframe.objectstorage.PartUploadGrant;
import com.eypasoft.euframe.objectstorage.UploadContext;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.MinIOContainer;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;

import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class S3CompatibleStorageProviderTest {

    private static final String USER = "minioadmin";
    private static final String PASSWORD = "minioadmin123";
    private static final String BUCKET = "storage-provider-test";
    private static final long MIB = 1024L * 1024;

    private MinIOContainer minio;
    private S3CompatibleStorageProvider provider;

    @BeforeAll
    void setUp() {
        assumeTrue(DockerClientFactory.instance().isDockerAvailable(), "Docker is required for MinIO integration tests");
        minio = MinioTestContainer.create()
                .withUserName(USER)
                .withPassword(PASSWORD);
        minio.start();
        URI endpoint = URI.create(minio.getS3URL());
        S3StorageProperties properties = new S3StorageProperties(
                endpoint,
                "us-east-1",
                BUCKET,
                USER,
                PASSWORD,
                Duration.ofMinutes(5),
                Duration.ofMinutes(10));
        provider = new S3CompatibleStorageProvider("minio", properties);
        try (S3Client admin = client(endpoint)) {
            admin.createBucket(CreateBucketRequest.builder().bucket(BUCKET).build());
        }
    }

    @AfterAll
    void tearDown() {
        if (provider != null) provider.close();
        if (minio != null) minio.stop();
    }

    @Test
    void directMultipartLifecycleBindsContentLengthAndSupportsIdempotency() throws Exception {
        byte[] first = bytes(Math.toIntExact(10 * MIB), 3);
        byte[] second = bytes(19, 7);
        UploadContext upload = initiate("objects/lifecycle.bin", first.length + second.length);

        PartUploadGrant firstGrant = provider.authorizePart(upload, 1, first.length);
        assertContentLengthIsSigned(firstGrant, first.length);
        assertTrue(URI.create(firstGrant.url()).getPath().startsWith("/" + BUCKET + "/"),
                "presigner must use path-style access for loopback/R2-compatible endpoints");
        put(firstGrant, first, 200);

        assertEquals(1, provider.listParts(upload).size());
        PartUploadGrant secondGrant = provider.authorizePart(upload, 2, second.length);
        assertContentLengthIsSigned(secondGrant, second.length);
        put(secondGrant, second, 200);
        assertEquals(2, provider.listParts(upload).size());

        CompletedObject completed = provider.completeUpload(upload);
        assertEquals(first.length + second.length, completed.byteSize());
        assertEquals(completed.byteSize(), provider.headObject(completed.object()).orElseThrow().byteSize());
        var metadata = provider.headObject(completed.object()).orElseThrow();
        assertArrayEquals(java.util.Arrays.copyOf(first, 16),
                provider.readObjectPrefix(completed.object(), metadata, 16).orElseThrow());
        try (var input = provider.openObjectForInspection(completed.object())) {
            byte[] expected = new byte[first.length + second.length];
            System.arraycopy(first, 0, expected, 0, first.length);
            System.arraycopy(second, 0, expected, first.length, second.length);
            assertArrayEquals(expected, input.readAllBytes());
        }
        assertEquals(completed.byteSize(), provider.completeUpload(upload).byteSize());

        provider.deleteObject(completed.object());
        provider.deleteObject(completed.object());
        assertFalse(provider.headObject(completed.object()).isPresent());
    }

    @Test
    void abortAndMissingUploadTranslationAreIdempotent() {
        UploadContext upload = initiate("objects/aborted.bin", 11);

        provider.abortUpload(upload);
        provider.abortUpload(upload);

        ObjectStorageException exception = assertThrows(ObjectStorageException.class,
                () -> provider.listParts(upload));
        assertEquals(ObjectStorageException.ErrorKind.UPLOAD_NOT_FOUND, exception.kind());
    }

    @Test
    void lostInitializationResponseCleansOnlyTheExactSessionKey() {
        UploadContext first = initiate("objects/lost.bin", 11);
        UploadContext duplicate = initiate("objects/lost.bin", 11);
        UploadContext unrelated = initiate("objects/lost.bin-other", 11);
        var command = new InitiateUploadCommand("objects/lost.bin", 11, "application/octet-stream", "lost.bin");
        provider.cleanupUninitializedUpload(command);
        provider.cleanupUninitializedUpload(command);
        assertThrows(ObjectStorageException.class, () -> provider.listParts(first));
        assertThrows(ObjectStorageException.class, () -> provider.listParts(duplicate));
        assertTrue(provider.listParts(unrelated).isEmpty());
        provider.abortUpload(unrelated);
    }

    @Test
    void rejectsIncorrectDeclaredPartLengthBeforePresigning() {
        UploadContext upload = initiate("objects/wrong-size.bin", 23);

        ObjectStorageException exception = assertThrows(ObjectStorageException.class,
                () -> provider.authorizePart(upload, 1, 22));
        assertEquals(ObjectStorageException.ErrorKind.PARTS_INCONSISTENT, exception.kind());
        provider.abortUpload(upload);
    }

    private UploadContext initiate(String key, long size) {
        InitiatedUpload initiated = provider.initiateUpload(
                new InitiateUploadCommand(key, size, "application/octet-stream", "test.bin"));
        return new UploadContext(
                key,
                initiated.providerUploadId(),
                size,
                "application/octet-stream",
                initiated.layout().partSize(),
                initiated.layout().totalParts());
    }

    private static void assertContentLengthIsSigned(PartUploadGrant grant, long expected) {
        assertEquals(Long.toString(expected), grant.headers().get("content-length"));
        Map<String, String> query = java.util.Arrays.stream(URI.create(grant.url()).getRawQuery().split("&"))
                .map(value -> value.split("=", 2))
                .collect(java.util.stream.Collectors.toMap(
                        value -> java.net.URLDecoder.decode(value[0], java.nio.charset.StandardCharsets.UTF_8)
                                .toLowerCase(Locale.ROOT),
                        value -> value.length == 1 ? "" : java.net.URLDecoder.decode(
                                value[1], java.nio.charset.StandardCharsets.UTF_8)));
        assertTrue(query.get("x-amz-signedheaders").split(";").length >= 2);
        assertTrue(java.util.Arrays.asList(query.get("x-amz-signedheaders").split(";"))
                .contains("content-length"));
    }

    private static void put(PartUploadGrant grant, byte[] body, int expectedStatus) throws Exception {
        okhttp3.Request.Builder request = new okhttp3.Request.Builder()
                .url(grant.url())
                .put(okhttp3.RequestBody.create(body, null));
        grant.headers().forEach(request::header);
        try (okhttp3.Response response = new okhttp3.OkHttpClient().newCall(request.build()).execute()) {
            String responseBody = response.body() == null ? "" : response.body().string();
            assertEquals(expectedStatus, response.code(), responseBody);
        }
    }

    private static S3Client client(URI endpoint) {
        return S3Client.builder()
                .httpClient(UrlConnectionHttpClient.create())
                .endpointOverride(endpoint)
                .region(Region.US_EAST_1)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(USER, PASSWORD)))
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
                .build();
    }

    private static byte[] bytes(int size, int seed) {
        byte[] content = new byte[size];
        for (int i = 0; i < size; i++) content[i] = (byte) (i * 17 + seed);
        return content;
    }
}
