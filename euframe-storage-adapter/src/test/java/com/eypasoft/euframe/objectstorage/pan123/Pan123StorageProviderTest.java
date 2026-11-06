package com.eypasoft.euframe.objectstorage.pan123;

import com.eypasoft.euframe.objectstorage.InitiatedUpload;
import com.eypasoft.euframe.objectstorage.ObjectStorageException;
import com.eypasoft.euframe.objectstorage.ObjectReadRange;
import com.eypasoft.euframe.objectstorage.ObjectStat;
import com.eypasoft.euframe.objectstorage.ReadGrantCommand;
import com.eypasoft.euframe.objectstorage.StorageObjectRef;
import com.eypasoft.euframe.objectstorage.UploadContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okhttp3.tls.HandshakeCertificates;
import okhttp3.tls.HeldCertificate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class Pan123StorageProviderTest {

    private static final String ACCESS_TOKEN = "access-token-must-not-leak";
    private static final String CLIENT_SECRET = "client-secret-must-not-leak";

    @TempDir
    Path temporaryRoot;

    private MockWebServer server;
    private Pan123StorageProvider provider;

    @BeforeEach
    void setUp() throws Exception {
        HeldCertificate certificate = new HeldCertificate.Builder()
                .commonName("localhost")
                .addSubjectAlternativeName("localhost")
                .addSubjectAlternativeName("127.0.0.1")
                .build();
        HandshakeCertificates serverCertificates = new HandshakeCertificates.Builder()
                .heldCertificate(certificate)
                .build();
        HandshakeCertificates clientCertificates = new HandshakeCertificates.Builder()
                .addTrustedCertificate(certificate.certificate())
                .build();
        server = new MockWebServer();
        server.setProtocols(java.util.List.of(Protocol.HTTP_1_1));
        server.useHttps(serverCertificates.sslSocketFactory(), false);
        server.start();
        OkHttpClient client = new OkHttpClient.Builder()
                .sslSocketFactory(clientCertificates.sslSocketFactory(), clientCertificates.trustManager())
                .build();
        Pan123StorageProperties properties = new Pan123StorageProperties(
                "client-id",
                CLIENT_SECRET,
                server.url("/").toString(),
                temporaryRoot,
                1,
                Set.of(".123pan.com"));
        provider = new Pan123StorageProvider("pan123", properties, new ObjectMapper().findAndRegisterModules(), client);
    }

    @AfterEach
    void tearDown() throws Exception {
        server.close();
    }

    @Test
    void orphanRecoveryPreservesAnObjectCommittedBeforeTheProcessCrashed() throws Exception {
        Path journal = oldJournal();
        provider.recoverOrphanedUploads(objectId -> {
            assertEquals("55", objectId);
            return true;
        }, uploadId -> true);
        assertFalse(java.nio.file.Files.exists(journal));
        assertEquals(0, server.getRequestCount(), "registered object must never be trashed");
    }

    @Test
    void orphanRecoveryDoesNotDeleteWhenTheRegistrationDatabaseIsUnavailable() throws Exception {
        Path journal = oldJournal();
        provider.recoverOrphanedUploads(objectId -> { throw new IllegalStateException("database unavailable"); }, uploadId -> true);
        org.junit.jupiter.api.Assertions.assertTrue(java.nio.file.Files.exists(journal));
        assertEquals(0, server.getRequestCount());
    }

    private Path oldJournal() throws Exception {
        Path directory = temporaryRoot.resolve("orphan-journal");
        java.nio.file.Files.createDirectories(directory);
        Path journal = directory.resolve("file-55.json");
        new ObjectMapper().findAndRegisterModules().writeValue(journal.toFile(),
                new Pan123UploadJournal.Entry("staging-id", "upload-id", 55L,
                        java.time.Instant.now().minusSeconds(7200)));
        return journal;
    }

    @Test
    void stagesProxyPartsWithoutSendingPlatformCredentials() throws Exception {
        byte[] content = {1, 2, 3, 4};
        InitiatedUpload initiated = provider.initiateUpload(
                new com.eypasoft.euframe.objectstorage.InitiateUploadCommand(
                        "objects/staged.bin", content.length, "application/octet-stream", "staged.bin"));
        UploadContext upload = new UploadContext(
                "objects/staged.bin",
                initiated.providerUploadId(),
                content.length,
                "application/octet-stream",
                initiated.layout().partSize(),
                initiated.layout().totalParts());

        provider.uploadProxyPart(upload, 1, content.length, new ByteArrayInputStream(content));

        assertEquals(1, provider.listParts(upload).size());
        assertEquals(content.length, provider.listParts(upload).getFirst().byteSize());
        assertEquals(0, server.getRequestCount());
    }

    @Test
    void rejectsUntrustedUploadServerBeforeSendingSlices() throws Exception {
        byte[] content = {1, 2, 3, 4};
        InitiatedUpload initiated = provider.initiateUpload(
                new com.eypasoft.euframe.objectstorage.InitiateUploadCommand(
                        "objects/untrusted.bin", content.length, "application/octet-stream", "untrusted.bin"));
        UploadContext upload = new UploadContext(
                "objects/untrusted.bin",
                initiated.providerUploadId(),
                content.length,
                "application/octet-stream",
                initiated.layout().partSize(),
                initiated.layout().totalParts());
        provider.uploadProxyPart(upload, 1, content.length, new ByteArrayInputStream(content));
        enqueueToken();
        server.enqueue(json(200,
                "{\"code\":0,\"data\":{\"reuse\":false,\"preuploadID\":\"preupload-1\","
                        + "\"sliceSize\":4,\"servers\":[\"https://attacker.example\"]}}"));

        ObjectStorageException exception = assertThrows(
                ObjectStorageException.class, () -> provider.completeUpload(upload));

        assertEquals(ObjectStorageException.ErrorKind.TRANSIENT, exception.kind());
        RecordedRequest token = server.takeRequest();
        RecordedRequest create = server.takeRequest();
        assertEquals("/api/v1/access_token", token.getPath());
        assertEquals("/upload/v2/file/create", create.getPath());
        assertEquals(2, server.getRequestCount());
    }

    @Test
    void redactsTokensAndSecretsFromProviderErrors() {
        enqueueToken();
        server.enqueue(json(500,
                "{\"accessToken\":\"" + ACCESS_TOKEN + "\",\"clientSecret\":\"" + CLIENT_SECRET
                        + "\",\"authorization\":\"Bearer " + ACCESS_TOKEN + "\"}"));
        server.enqueue(json(400,
                "{\"message\":\"Bearer " + ACCESS_TOKEN + " clientSecret=" + CLIENT_SECRET + "\"}"));

        ObjectStorageException exception = assertThrows(ObjectStorageException.class,
                () -> provider.createReadGrant(new ReadGrantCommand(
                        new StorageObjectRef("objects/file.bin", "42"),
                        ReadGrantCommand.Disposition.INLINE,
                        "file.bin",
                        java.time.Duration.ofMinutes(1))));

        String failures = exceptionChain(exception);
        assertFalse(failures.contains(ACCESS_TOKEN));
        assertFalse(failures.contains(CLIENT_SECRET));
    }

    @Test
    void rejectsDownloadUrlsWithUserInfo() throws Exception {
        enqueueToken();
        server.enqueue(json(200,
                "{\"code\":0,\"data\":{\"downloadUrl\":\"https://user@downloads.123pan.com/file\"}}"));

        assertThrows(ObjectStorageException.class,
                () -> provider.createReadGrant(new ReadGrantCommand(
                        new StorageObjectRef("objects/file.bin", "42"),
                        ReadGrantCommand.Disposition.INLINE,
                        "file.bin",
                        java.time.Duration.ofMinutes(1))));

        RecordedRequest token = server.takeRequest();
        RecordedRequest downloadInfo = server.takeRequest();
        assertEquals("/api/v1/access_token", token.getPath());
        assertEquals("/api/v1/file/download_info?fileId=42", downloadInfo.getPath());
        assertEquals("Bearer " + ACCESS_TOKEN, downloadInfo.getHeader("Authorization"));
    }

    @Test
    void inspectionStreamCloseReleasesHttpResponse() throws Exception {
        enqueueToken();
        String body = "inspection-content";
        server.enqueue(json(200,
                "{\"code\":0,\"data\":{\"downloadUrl\":\"" + server.url("/download/file").toString()
                        + "\"}}"));
        server.enqueue(new MockResponse().setResponseCode(200).setBody(body));

        try (InputStream input = provider.openObjectForInspection(
                new StorageObjectRef("objects/file.bin", "42"))) {
            assertEquals(body, new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
        }
        RecordedRequest token = server.takeRequest();
        RecordedRequest downloadInfo = server.takeRequest();
        RecordedRequest download = server.takeRequest();
        assertEquals("/api/v1/access_token", token.getPath());
        assertEquals("/api/v1/file/download_info?fileId=42", downloadInfo.getPath());
        assertEquals("/download/file", download.getPath());
    }

    @Test
    void rangeDownloadRequestsOnlyTheTailWithoutSendingApiCredentialsToTheDownloadHost() throws Exception {
        enqueueDownloadLink();
        server.enqueue(new MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 7-9/10").setBody("789"));
        try (InputStream input = provider.openObjectRange(new StorageObjectRef("file.bin", "42"),
                new ObjectReadRange(7, 3, new ObjectStat(10, null, null, null)))) {
            assertEquals("789", new String(input.readAllBytes(), java.nio.charset.StandardCharsets.US_ASCII));
        }
        server.takeRequest();
        server.takeRequest();
        RecordedRequest download = server.takeRequest();
        assertEquals("bytes=7-9", download.getHeader("Range"));
        assertEquals("identity", download.getHeader("Accept-Encoding"));
        org.junit.jupiter.api.Assertions.assertNull(download.getHeader("Authorization"));
    }

    @ParameterizedTest
    @ValueSource(ints = {200, 206})
    void rangeDownloadRefusesIgnoredOrIncorrectRanges(int status) {
        enqueueDownloadLink();
        server.enqueue(new MockResponse().setResponseCode(status).setHeader("Content-Range", "bytes 0-2/10").setBody("012"));
        assertThrows(ObjectStorageException.class, () -> provider.openObjectRange(new StorageObjectRef("file.bin", "42"),
                new ObjectReadRange(7, 3, new ObjectStat(10, null, null, null))));
    }

    private void enqueueDownloadLink() {
        enqueueToken();
        server.enqueue(json(200, "{\"code\":0,\"data\":{\"downloadUrl\":\"" + server.url("/download/file") + "\"}}"));
    }

    private void enqueueToken() {
        server.enqueue(json(200,
                "{\"code\":0,\"data\":{\"accessToken\":\"" + ACCESS_TOKEN + "\",\"expiredAt\":\""
                        + OffsetDateTime.now().plusHours(1) + "\"}}"));
    }

    private static MockResponse json(int status, String body) {
        return new MockResponse()
                .setResponseCode(status)
                .addHeader("Content-Type", "application/json")
                .setBody(body);
    }

    private static String exceptionChain(Throwable failure) {
        StringBuilder messages = new StringBuilder();
        for (Throwable current = failure; current != null; current = current.getCause()) {
            messages.append(current.getMessage()).append('\n');
        }
        return messages.toString();
    }
}
