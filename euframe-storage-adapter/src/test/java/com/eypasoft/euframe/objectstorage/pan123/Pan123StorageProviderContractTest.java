package com.eypasoft.euframe.objectstorage.pan123;

import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderContract;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.tls.HandshakeCertificates;
import okhttp3.tls.HeldCertificate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

/** Against {@link Fake123Platform} over HTTPS: the managed upload protocol runs end to end. */
class Pan123StorageProviderContractTest extends ObjectStorageProviderContract {

    @TempDir
    Path stagingRoot;

    private MockWebServer server;
    private Pan123StorageProvider provider;

    @BeforeEach
    void startPlatform() throws IOException {
        HeldCertificate certificate = new HeldCertificate.Builder()
                .commonName("localhost")
                .addSubjectAlternativeName("localhost")
                .addSubjectAlternativeName("127.0.0.1")
                .build();
        Fake123Platform platform = new Fake123Platform();
        server = new MockWebServer();
        server.setProtocols(List.of(Protocol.HTTP_1_1));
        server.useHttps(new HandshakeCertificates.Builder().heldCertificate(certificate).build().sslSocketFactory(), false);
        server.setDispatcher(platform);
        server.start();
        String base = server.url("/").toString();
        platform.origin(base.substring(0, base.length() - 1));
        HandshakeCertificates trusted = new HandshakeCertificates.Builder()
                .addTrustedCertificate(certificate.certificate())
                .build();
        OkHttpClient http = new OkHttpClient.Builder()
                .sslSocketFactory(trusted.sslSocketFactory(), trusted.trustManager())
                .build();
        // 上传服务器只认白名单里的域名：这里就是假平台自己
        Pan123StorageProperties properties = new Pan123StorageProperties(
                "client-id", "client-secret", base, stagingRoot, 1, Set.of("." + server.url("/").host()));
        provider = new Pan123StorageProvider("pan123-contract", properties, new ObjectMapper().findAndRegisterModules(), http);
    }

    @AfterEach
    void stopPlatform() throws IOException {
        server.close();
    }

    @Override
    protected ObjectStorageProvider provider() {
        return provider;
    }
}
