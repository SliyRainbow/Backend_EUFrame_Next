package com.eypasoft.euframe;

import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.objectstorage.DeliveryMode;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderFactory;
import com.eypasoft.euframe.objectstorage.ProviderDescriptor;
import com.eypasoft.euframe.objectstorage.ReadGrant;
import com.eypasoft.euframe.objectstorage.ReadGrantCommand;
import com.eypasoft.euframe.objectstorage.StorageAdapterDescriptor;
import com.eypasoft.euframe.objectstorage.StorageCapability;
import com.eypasoft.euframe.objectstorage.StorageLocationDefinition;
import com.eypasoft.euframe.system.service.StorageLocationAdminService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Import(MediaAccessGrantHttpIntegrationTest.Plugin.class)
class MediaAccessGrantHttpIntegrationTest extends ApplicationHttpTestSupport {
    private final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    private final ObjectMapper json = JsonMapper.builder().build();
    @TempDir Path root;

    @BeforeEach
    void resetCachedSessionCookieDomain(@Autowired MediaDeliveryPort delivery) {
        ReflectionTestUtils.setField(delivery, "cookieDomain", null);
    }

    @Test
    void nativeLocalTicketsAreScopedReplayableForRangesAndRevokedWithTheUserSession(
            @Autowired JdbcTemplate jdbc, @Autowired StorageLocationAdminService locations) throws Exception {
        String bearer = nativeLogin("native-media");
        long owner = jdbc.queryForObject("SELECT id FROM identity.user_account WHERE username='native-media'", Long.class);
        locations.save(new StorageLocationAdminService.SaveLocation("grant-local", "Local test", "local", true, false,
                "application-stream", "", Map.of("root", root.toString()), Map.of()));
        byte[] media = "0123456789".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        Files.write(root.resolve("test.mp4"), media);
        long asset = asset(jdbc, owner, "grant-local", "test.mp4", media.length);
        String endpoint = "/api/v1/media/" + asset + "/grants";
        var grantResponse = call("POST", endpoint, bearer, Map.of("purpose", "PREVIEW"));
        assertThat(grantResponse.statusCode()).as(grantResponse.body()).isEqualTo(200);
        assertThat(grantResponse.headers().allValues("Set-Cookie")).isEmpty();
        var grant = body(grantResponse).path("data");
        String mediaBearer = grant.path("headers").path("Authorization").asText();
        assertThat(mediaBearer).startsWith("Bearer ").isNotEqualTo(bearer);
        String url = grant.path("url").asText();
        for (int start : new int[]{0, 5}) {
            var range = raw(HttpRequest.newBuilder(uri(url)).header("Authorization", mediaBearer).header("Range", "bytes=" + start + "-" + (start + 2)).GET());
            assertThat(range.statusCode()).isEqualTo(206);
            assertThat(range.body()).isEqualTo(start == 0 ? "012" : "567");
        }
        assertThat(call("GET", "/api/v1/me/profile", mediaBearer, null).statusCode()).isEqualTo(401);
        assertThat(call("GET", url.replace("/" + asset + "/", "/" + (asset + 1) + "/"), mediaBearer, null).statusCode()).isGreaterThanOrEqualTo(400);
        assertThat(call("GET", url.replace("inline", "attachment"), mediaBearer, null).statusCode()).isGreaterThanOrEqualTo(400);
        // A scoped token cannot enter the browser path and cause a redirect to a remote origin.
        assertThat(raw(HttpRequest.newBuilder(uri(url)).header("Authorization", mediaBearer)
                .header("Cookie", "euframe_token=conflicting").GET()).statusCode()).isEqualTo(400);
        var head = raw(HttpRequest.newBuilder(uri(url)).header("Authorization", mediaBearer).method("HEAD", HttpRequest.BodyPublishers.noBody()));
        assertThat(head.statusCode()).isEqualTo(200);
        assertThat(head.body()).isEmpty();
        jdbc.update("UPDATE identity.auth_session SET revoked_at=now() WHERE user_id=? AND client_channel='NATIVE'", owner);
        assertThat(call("GET", url, mediaBearer, null).statusCode()).isGreaterThanOrEqualTo(400);
    }

    @Test
    void aNewProviderPluginCanGrantRemoteAccessWithoutAnyBodyRead(
            @Autowired JdbcTemplate jdbc, @Autowired StorageLocationAdminService locations, @Autowired CloudPlugin plugin) throws Exception {
        String bearer = nativeLogin("cloud-media");
        long owner = jdbc.queryForObject("SELECT id FROM identity.user_account WHERE username='cloud-media'", Long.class);
        locations.save(new StorageLocationAdminService.SaveLocation("grant-cloud", "Cloud plugin", "test-cloud-plugin", true, false,
                "provider-presign", "", Map.of(), Map.of()));
        long asset = asset(jdbc, owner, "grant-cloud", "huge.mp4", 5L * 1024 * 1024 * 1024);
        var rawRead = raw(HttpRequest.newBuilder(uri("/api/v1/media/" + asset + "/content"))
                .header("Authorization", bearer).header("Sec-Fetch-Site", "same-origin").header("Sec-Fetch-Dest", "video").GET());
        assertThat(rawRead.statusCode()).isEqualTo(403);
        assertThat(rawRead.headers().firstValue("Location")).isEmpty();
        var response = call("POST", "/api/v1/media/" + asset + "/grants", bearer, Map.of("purpose", "PREVIEW"));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonNode grant = body(response).path("data");
        assertThat(grant.path("url").asText()).isEqualTo("https://objects.example.test/private/signed");
        assertThat(grant.path("credentials").asText()).isEqualTo("omit");
        assertThat(grant.path("headers").size()).isZero();
        assertThat(response.headers().firstValue("Cache-Control").orElseThrow()).contains("no-store");
        assertThat(response.body()).doesNotContain("storageKey", "clientSecret", bearer);
        verify(plugin.provider, never()).headObject(any());
        verify(plugin.provider, never()).openObjectForInspection(any());
        verify(plugin.provider, never()).openObjectRange(any(), any());
        // The stable browser file address also redirects instead of relaying bytes through the origin.
        jdbc.update("UPDATE content.media_asset SET publicly_readable = true WHERE id=?", asset);
        var browserFile = HttpRequest.newBuilder(uri("/api/v1/media/" + asset + "/content"))
                .header("Sec-Fetch-Site", "same-origin").header("Sec-Fetch-Dest", "video").GET();
        var redirected = raw(browserFile);
        assertThat(redirected.statusCode()).isEqualTo(307);
        assertThat(redirected.headers().firstValue("Location")).contains("https://objects.example.test/private/signed");
        verify(plugin.provider, never()).openObjectForInspection(any());
        verify(plugin.provider, never()).openObjectRange(any(), any());
        jdbc.update("UPDATE content.media_asset SET publicly_readable = false WHERE id=?", asset);
        String outsider = nativeLogin("other-media");
        assertThat(call("POST", "/api/v1/media/" + asset + "/grants", outsider,
                Map.of("purpose", "PREVIEW")).statusCode()).isEqualTo(404);
    }

    @Test
    void nativeBearerClientAndCookielessSiteOriginReceiveOpenGatewayGrantsWhileUntrustedCrossOriginRequiresBearer(
            @Autowired JdbcTemplate jdbc,
            @Autowired StorageLocationAdminService locations,
            @Autowired com.eypasoft.euframe.system.service.SysConfigService sysConfigs,
            @Autowired CloudPlugin plugin) throws Exception {
        clearInvocations(plugin.provider);
        sysConfigs.saveConfig("site_basic", "基础设置", Map.of("siteUrl", "https://example.com"), "");
        String bearer = nativeLogin("gateway-native-media");
        long owner = jdbc.queryForObject("SELECT id FROM identity.user_account WHERE username='gateway-native-media'", Long.class);
        locations.save(new StorageLocationAdminService.SaveLocation("grant-gateway", "Worker gateway", "test-cloud-plugin", true, false,
                "worker-gateway", "https://file.example.com",
                Map.of("workerGatewayAudience", "file.example.com", "workerGatewayKeyId", "k1"),
                Map.of("workerGatewayTokenSecret", java.util.Base64.getEncoder().encodeToString(new byte[32]))));
        long asset = asset(jdbc, owner, "grant-gateway", "uploads/9/pony.mp4", 4096);
        jdbc.update("UPDATE content.media_asset SET publicly_readable = true WHERE id=?", asset);

        var response = call("POST", "/api/v1/media/" + asset + "/grants", bearer, Map.of("purpose", "PREVIEW"));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
        JsonNode grant = body(response).path("data");
        String openBinding = com.eypasoft.euframe.content.adapter.out.delivery.WorkerGatewaySigner.OPEN_BINDING;
        assertThat(grant.path("url").asText())
                .startsWith("https://file.example.com/v2/o/")
                .contains("b=" + openBinding);
        assertThat(grant.path("credentials").asText()).isEqualTo("omit");
        assertThat(grant.path("headers").size()).isZero();
        verify(plugin.provider, never()).createReadGrant(any());

        // Anonymous external Origin without Bearer token must be rejected: 403 without CSRF header, and 401 even if CSRF header is supplied.
        var anonymousCrossOriginNoCsrf = raw(HttpRequest.newBuilder(uri("/api/v1/media/" + asset + "/grants"))
                .header("Origin", "https://untrusted-third-party.example")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("purpose", "PREVIEW")))));
        assertThat(anonymousCrossOriginNoCsrf.statusCode()).isEqualTo(403);

        var anonymousCrossOriginWithCsrf = raw(HttpRequest.newBuilder(uri("/api/v1/media/" + asset + "/grants"))
                .header("Origin", "https://untrusted-third-party.example")
                .header("X-EUFrame-CSRF", "1")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("purpose", "PREVIEW")))));
        assertThat(anonymousCrossOriginWithCsrf.statusCode()).isEqualTo(401);

        // Authenticated third-party OAuth/PAT Bearer client with external Origin receives OPEN grant.
        var authenticatedCrossOrigin = raw(HttpRequest.newBuilder(uri("/api/v1/media/" + asset + "/grants"))
                .header("Origin", "https://custom-pony-ui.example")
                .header("Authorization", bearer)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("purpose", "PREVIEW")))));
        assertThat(authenticatedCrossOrigin.statusCode()).isEqualTo(200);
        assertThat(body(authenticatedCrossOrigin).path("data").path("credentials").asText()).isEqualTo("omit");
        assertThat(body(authenticatedCrossOrigin).path("data").path("url").asText()).contains("b=" + openBinding);

        // Allowed cookieless local dev origin (http://localhost:3000 in default allowed-origins vs example.com siteUrl) receives OPEN grant.
        var localDevOrigin = raw(HttpRequest.newBuilder(uri("/api/v1/media/" + asset + "/grants"))
                .header("Origin", "http://localhost:3000")
                .header("X-EUFrame-CSRF", "1")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("purpose", "PREVIEW")))));
        assertThat(localDevOrigin.statusCode()).isEqualTo(200);
        assertThat(body(localDevOrigin).path("data").path("credentials").asText()).isEqualTo("omit");
        assertThat(body(localDevOrigin).path("data").path("url").asText()).contains("b=" + openBinding);
    }

    @Test
    void browserDownloadConsumesItsLocalTicketOnlyWhenTransferringBytes(
            @Autowired JdbcTemplate jdbc, @Autowired StorageLocationAdminService locations) throws Exception {
        var registered = call("POST", "/api/v1/auth/register", null, Map.of(
                "username", "download-probe", "email", "download-probe@example.test", "password", "Password1234"));
        assertThat(registered.statusCode()).isEqualTo(201);
        var login = call("POST", "/api/v1/auth/login", null, Map.of("account", "download-probe", "password", "Password1234"));
        assertThat(login.statusCode()).isEqualTo(200);
        String loginCookie = login.headers().allValues("Set-Cookie").stream()
                .filter(value -> value.startsWith("euframe_token=")).findFirst().orElseThrow().split(";", 2)[0];
        String cookie = loginCookie + "; euframe_media=" + "s".repeat(43);
        long owner = jdbc.queryForObject("SELECT id FROM identity.user_account WHERE username='download-probe'", Long.class);
        locations.save(new StorageLocationAdminService.SaveLocation("attachment-local", "Local attachments", "local", true, false,
                "application-stream", "", Map.of("root", root.toString()), Map.of()));
        Files.writeString(root.resolve("book.txt"), "local bytes");
        long asset = asset(jdbc, owner, "attachment-local", "book.txt", 11);
        var grant = raw(HttpRequest.newBuilder(uri("/api/v1/media/" + asset + "/grants"))
                .header("Cookie", cookie).header("X-EUFrame-CSRF", "1").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("purpose", "DOWNLOAD")))));
        assertThat(grant.statusCode()).isEqualTo(200);
        var url = uri(body(grant).path("data").path("url").asText());
        var read = HttpRequest.newBuilder(url).header("Cookie", cookie)
                .header("Sec-Fetch-Site", "same-origin").header("Sec-Fetch-Dest", "document");
        var head = raw(read.copy().method("HEAD", HttpRequest.BodyPublishers.noBody()));
        assertThat(head.statusCode()).isEqualTo(200);
        assertThat(head.body()).isEmpty();
        var etag = head.headers().firstValue("ETag").orElseThrow();
        assertThat(raw(read.copy().header("If-None-Match", etag).GET()).statusCode()).isEqualTo(304);
        assertThat(raw(read.copy().header("Range", "bytes=100-120").GET()).statusCode()).isEqualTo(416);
        var part = raw(read.copy().header("Range", "bytes=0-4").GET());
        assertThat(part.statusCode()).isEqualTo(206);
        assertThat(part.body()).isEqualTo("local");
        assertThat(raw(read.GET()).statusCode()).isEqualTo(403);
    }

    private String nativeLogin(String account) throws Exception {
        var registered = call("POST", "/api/v1/auth/register", null,
                Map.of("username", account, "email", account + "@example.test", "password", "Password1234"));
        assertThat(registered.statusCode()).as(registered.body()).isEqualTo(201);
        var login = call("POST", "/api/v1/auth/login", null, Map.of("account", account, "password", "Password1234"));
        assertThat(login.statusCode()).as("web login").isEqualTo(200);
        String cookie = login.headers().allValues("Set-Cookie").stream()
                .filter(value -> value.startsWith("euframe_token=")).findFirst().orElseThrow().split(";", 2)[0];
        var issued = raw(HttpRequest.newBuilder(uri("/api/v1/me/tokens"))
                .header("Cookie", cookie).header("X-EUFrame-CSRF", "1").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("name", "Media client", "expiresInDays", 7)))));
        assertThat(issued.statusCode()).as("issue personal token").isEqualTo(201);
        return "Bearer " + body(issued).path("data").path("token").asText();
    }

    private long asset(JdbcTemplate jdbc, long owner, String location, String key, long size) {
        return jdbc.queryForObject("""
                INSERT INTO content.media_asset(owner_id,storage_location_code,bucket_name,storage_key,original_filename,media_kind,mime_type,byte_size,status)
                VALUES (?,?,'bucket',?,'work.mp4','VIDEO','video/mp4',?,'READY') RETURNING id
                """, Long.class, owner, location, key, size);
    }

    private URI uri(String path) { return URI.create("http://127.0.0.1:" + port + path); }
    private JsonNode body(HttpResponse<String> response) throws Exception { return json.readTree(response.body()); }

    private HttpResponse<String> call(String method, String path, String bearer, Object body) throws Exception {
        var request = HttpRequest.newBuilder(uri(path)).header("Content-Type", "application/json").header("X-EUFrame-CSRF", "1");
        if (bearer != null) request.header("Authorization", bearer);
        return raw(request.method(
                method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))));
    }

    private HttpResponse<String> raw(HttpRequest.Builder builder) throws Exception {
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Plugin {
        @Bean CloudPlugin cloudPlugin() { return new CloudPlugin(); }
    }

    static final class CloudPlugin implements ObjectStorageProviderFactory {
        final ObjectStorageProvider provider = mock(ObjectStorageProvider.class);
        CloudPlugin() {
            var description = mock(ProviderDescriptor.class);
            when(provider.describe()).thenReturn(description);
            when(description.supports(StorageCapability.TEMPORARY_READ_URL)).thenReturn(true);
            when(provider.createReadGrant(any())).thenAnswer(invocation -> {
                ReadGrantCommand command = invocation.getArgument(0);
                return new ReadGrant("https://objects.example.test/private/signed", Instant.now().plus(command.ttl()));
            });
        }
        @Override public StorageAdapterDescriptor descriptor() {
            return new StorageAdapterDescriptor("test-cloud-plugin", "Fixture provider", "Independent plugin",
                    List.of(), List.of(DeliveryMode.PROVIDER_PRESIGN, DeliveryMode.WORKER_GATEWAY));
        }
        @Override public ObjectStorageProvider create(StorageLocationDefinition location) { return provider; }
    }
}
