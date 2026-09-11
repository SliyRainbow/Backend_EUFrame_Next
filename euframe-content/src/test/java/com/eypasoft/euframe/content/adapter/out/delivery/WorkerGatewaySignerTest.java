package com.eypasoft.euframe.content.adapter.out.delivery;

import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkerGatewaySignerTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Instant NOW = Instant.parse("2026-08-06T00:00:00Z");
    private static final byte[] SECRET_BYTES = secretBytes();
    private static final String SECRET = Base64.getEncoder().encodeToString(SECRET_BYTES);

    @Test
    void createsCanonicalWorkerCompatiblePreviewToken() throws Exception {
        WorkerGatewaySigner signer = signer(false, "https://bucket.example.test", SECRET);

        MediaDeliveryPort.AccessGrant grant = signer.issue(
                "content/42/2026/08/brand video.mp4", "brand video.mp4", MediaDeliveryPort.Disposition.INLINE);

        URI uri = URI.create(grant.url());
        String expectedPath = "/v1/o/" + Base64.getUrlEncoder().withoutPadding().encodeToString(
                "content/42/2026/08/brand video.mp4".getBytes(StandardCharsets.UTF_8));
        assertEquals(expectedPath, uri.getPath());
        assertEquals(NOW.plus(Duration.ofHours(1)), grant.expiresAt());

        String token = uri.getRawQuery().substring("token=".length());
        String[] parts = token.split("\\.");
        assertEquals(4, parts.length);
        assertEquals("v1", parts[0]);
        assertEquals("v1", parts[1]);
        assertFalse(parts[2].contains("="));
        assertFalse(parts[3].contains("="));

        byte[] payloadBytes = Base64.getUrlDecoder().decode(parts[2]);
        assertEquals(parts[2], Base64.getUrlEncoder().withoutPadding().encodeToString(payloadBytes));
        JsonNode payload = JSON.readTree(payloadBytes);
        assertEquals("bucket.example.test", payload.path("aud").asText());
        assertEquals(expectedPath, payload.path("path").asText());
        assertEquals("content/42/2026/08/brand video.mp4", payload.path("key").asText());
        assertEquals("read", payload.path("cap").asText());
        assertEquals("inline", payload.path("disp").asText());
        assertEquals("brand video.mp4", payload.path("filename").asText());
        assertEquals(NOW.getEpochSecond(), payload.path("iat").asLong());
        assertEquals(NOW.plusSeconds(3600).getEpochSecond(), payload.path("exp").asLong());

        Mac hmac = Mac.getInstance("HmacSHA256");
        hmac.init(new SecretKeySpec(SECRET_BYTES, "HmacSHA256"));
        byte[] expectedSignature = hmac.doFinal((parts[0] + "." + parts[1] + "." + parts[2])
                .getBytes(StandardCharsets.US_ASCII));
        assertArrayEquals(expectedSignature, Base64.getUrlDecoder().decode(parts[3]));
    }

    @Test
    void usesFiveMinuteTtlForDownload() {
        MediaDeliveryPort.AccessGrant grant = signer(false, "https://bucket.example.test", SECRET)
                .issue("content/file.bin", "file.bin", MediaDeliveryPort.Disposition.ATTACHMENT);

        assertEquals(NOW.plus(Duration.ofMinutes(5)), grant.expiresAt());
    }

    @Test
    void rejectsShortOrNonCanonicalSecrets() {
        String shortSecret = Base64.getEncoder().encodeToString(new byte[31]);
        assertThrows(IllegalStateException.class,
                () -> signer(false, "https://bucket.example.test", shortSecret));
        assertThrows(IllegalStateException.class,
                () -> signer(false, "https://bucket.example.test", SECRET + "="));
    }

    @Test
    void enforcesHttpsAndOriginOnlyGatewayInProduction() {
        assertThrows(IllegalStateException.class,
                () -> signer(true, "http://bucket.example.test", SECRET));
        assertThrows(IllegalStateException.class,
                () -> signer(false, "https://bucket.example.test/media", SECRET));
        assertTrue(signer(false, "http://localhost:8787", SECRET)
                .issue("content/file.bin", "file.bin", MediaDeliveryPort.Disposition.INLINE)
                .url().startsWith("http://localhost:8787/v1/o/"));
    }

    @Test
    void requiresAudienceToMatchGatewayHost() {
        assertThrows(IllegalStateException.class, () -> new WorkerGatewaySigner(
                "https://bucket.example.test", "other.example.test", "v1", SECRET,
                false, JSON, Clock.fixed(NOW, ZoneOffset.UTC)));
    }

    private static WorkerGatewaySigner signer(boolean production, String baseUrl, String secret) {
        URI uri = URI.create(baseUrl);
        return new WorkerGatewaySigner(
                baseUrl, uri.getAuthority(), "v1", secret,
                production, JSON, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static byte[] secretBytes() {
        byte[] secret = new byte[32];
        for (int i = 0; i < secret.length; i++) secret[i] = (byte) (i + 1);
        return secret;
    }
}
