package com.eypasoft.euframe.content.adapter.out.delivery;

import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort.BrowserSession;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkerGatewaySignerTest {

    // Shared with the Worker's test/token.test.js: same secret (bytes 1..32), key, expiry and session cookie.
    private static final String SECRET = Base64.getEncoder().encodeToString(secretBytes());
    private static final BrowserSession SESSION = new BrowserSession("sZ0wJ8m2Qy3vX1tK7pL4nR9cF6hD5bG2aE8uW0iO3yT");
    private static final String KEY = "uploads/2023/10/示例 图片.jpg";
    private static final Instant VECTOR_NOW = Instant.ofEpochSecond(1767225000L);
    private static final String VECTOR_INLINE = "https://file.eqmemory.cn/v2/o/dXBsb2Fkcy8yMDIzLzEwL-ekuuS-iyDlm77niYcuanBn"
            + "?e=1767225600&b=NeeRJJ3aM8cReaxOkX4cMl4ST_AIQfY5Ci6_msSfkpg&k=k1&s=BFsE1frgafzDI9DPu_VUzvDFK6DgzSaw26-AL-_-fxQ";
    private static final String VECTOR_ATTACHMENT = "https://file.eqmemory.cn/v2/o/dXBsb2Fkcy8yMDIzLzEwL-ekuuS-iyDlm77niYcuanBn"
            + "?e=1767225600&b=NeeRJJ3aM8cReaxOkX4cMl4ST_AIQfY5Ci6_msSfkpg&k=k1&d=1&n=56S65L6LIOWbvueJhy5qcGc"
            + "&j=AAECAwQFBgcICQoLDA0ODw&s=cdJ0lVUTlB6_50AUTwpGpP-e-V2qZSQhKB9EMwQRB_8";

    @Test
    void issuesExactlyTheLinksTheWorkerVerifies() {
        WorkerGatewaySigner signer = signer("https://file.eqmemory.cn", VECTOR_NOW, false);

        assertEquals("NeeRJJ3aM8cReaxOkX4cMl4ST_AIQfY5Ci6_msSfkpg", WorkerGatewaySigner.binding(SESSION));
        MediaDeliveryPort.AccessGrant inline = signer.inline(KEY, SESSION, Duration.ZERO, Duration.ofMinutes(10));
        assertEquals(VECTOR_INLINE, inline.url());
        assertEquals(Instant.ofEpochSecond(1767225600L), inline.expiresAt());
        assertEquals(VECTOR_ATTACHMENT, signer.attachment(KEY, "示例 图片.jpg", SESSION, Duration.ofMinutes(10)).url());
    }

    @Test
    void issuesDomainSeparatedOpenLinksForAuthenticatedApiAndCookielessDevOrigins() {
        WorkerGatewaySigner signer = signer("https://file.eqmemory.cn", VECTOR_NOW, false);
        assertEquals(43, WorkerGatewaySigner.OPEN_BINDING.length());
        assertNotEquals(WorkerGatewaySigner.OPEN_BINDING, WorkerGatewaySigner.binding(SESSION));

        MediaDeliveryPort.AccessGrant openInline = signer.openInline(KEY, Duration.ofMinutes(15), Duration.ofMinutes(5));
        assertTrue(openInline.url().contains("&b=" + WorkerGatewaySigner.OPEN_BINDING + "&k=k1&s="));
        assertNotEquals(VECTOR_INLINE, openInline.url());

        MediaDeliveryPort.AccessGrant openDownload = signer.openAttachment(KEY, "示例 图片.jpg", Duration.ofMinutes(10));
        assertTrue(openDownload.url().contains("&b=" + WorkerGatewaySigner.OPEN_BINDING + "&k=k1&d=1&n="));
        assertNotEquals(VECTOR_ATTACHMENT, openDownload.url());
    }

    @Test
    void roundsInlineExpiryUpSoTheSameBrowserKeepsOneUrlPerStep() {
        Instant start = Instant.parse("2026-10-12T08:00:30Z");
        Duration minimum = Duration.ofMinutes(20);
        Duration step = Duration.ofMinutes(10);
        String first = signer("https://file.eqmemory.cn", start, false).inline(KEY, SESSION, minimum, step).url();
        MediaDeliveryPort.AccessGrant later = signer("https://file.eqmemory.cn", start.plusSeconds(500), false)
                .inline(KEY, SESSION, minimum, step);
        assertEquals(first, later.url());
        // Valid for at least the minimum, at most the minimum plus one step.
        assertTrue(!later.expiresAt().isBefore(start.plusSeconds(500).plus(minimum)));
        assertTrue(!later.expiresAt().isAfter(start.plus(minimum).plus(step)));

        String nextStep = signer("https://file.eqmemory.cn", start.plusSeconds(600), false).inline(KEY, SESSION, minimum, step).url();
        assertNotEquals(first, nextStep);
        String otherBrowser = signer("https://file.eqmemory.cn", start, false)
                .inline(KEY, new BrowserSession("A".repeat(43)), minimum, step).url();
        assertNotEquals(first, otherBrowser);
    }

    @Test
    void rejectsSitePathsSoFilesCannotFallBackToAnApplicationProxy() {
        assertThrows(IllegalStateException.class, () -> signer("/media", VECTOR_NOW, true));
        assertThrows(IllegalStateException.class, () -> signer("/media/", VECTOR_NOW, false));
        assertThrows(IllegalStateException.class, () -> signer("/media?x=1", VECTOR_NOW, false));
    }

    @Test
    void absoluteBaseMustBeTheGatewayOriginOverHttpsInProduction() {
        assertThrows(IllegalStateException.class, () -> signer("http://file.eqmemory.cn", VECTOR_NOW, true));
        assertThrows(IllegalStateException.class, () -> signer("https://file.eqmemory.cn/media", VECTOR_NOW, false));
        assertThrows(IllegalStateException.class, () -> new WorkerGatewaySigner(
                "https://other.eqmemory.cn", "file.eqmemory.cn", "k1", SECRET, false, Clock.fixed(VECTOR_NOW, ZoneOffset.UTC)));
        assertTrue(new WorkerGatewaySigner("http://localhost:8787", "localhost:8787", "k1", SECRET, false,
                Clock.fixed(VECTOR_NOW, ZoneOffset.UTC)).inline(KEY, SESSION, Duration.ZERO, Duration.ofMinutes(1))
                .url().startsWith("http://localhost:8787/v2/o/"));
    }

    @Test
    void rejectsShortOrNonCanonicalSecretsAndBadKeyIds() {
        Clock clock = Clock.fixed(VECTOR_NOW, ZoneOffset.UTC);
        String shortSecret = Base64.getEncoder().encodeToString(new byte[31]);
        assertThrows(IllegalStateException.class, () -> new WorkerGatewaySigner(
                "https://file.eqmemory.cn", "file.eqmemory.cn", "k1", shortSecret, false, clock));
        assertThrows(IllegalStateException.class, () -> new WorkerGatewaySigner(
                "https://file.eqmemory.cn", "file.eqmemory.cn", "k1", SECRET + "=", false, clock));
        assertThrows(IllegalStateException.class, () -> new WorkerGatewaySigner(
                "https://file.eqmemory.cn", "file.eqmemory.cn", "k 1", SECRET, false, clock));
    }

    @Test
    void downloadNamesAreCleanedBeforeTheyAreSigned() {
        WorkerGatewaySigner signer = signer("https://file.eqmemory.cn", VECTOR_NOW, false);
        assertEquals(signer.attachment(KEY, "report.pdf", SESSION, Duration.ofMinutes(5)).url(),
                signer.attachment(KEY, "re\0port.pdf\n", SESSION, Duration.ofMinutes(5)).url());
        String blank = signer.attachment(KEY, "  ", SESSION, Duration.ofMinutes(5)).url();
        String encodedName = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("download".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertTrue(blank.contains("&n=" + encodedName));
    }

    @Test
    void everyDownloadAuthorizationHasADifferentNonceEvenWithinOneSecond() {
        WorkerGatewaySigner signer = new WorkerGatewaySigner("https://file.eqmemory.cn", "file.eqmemory.cn", "k1",
                SECRET, true, Clock.fixed(VECTOR_NOW, ZoneOffset.UTC));
        String first = signer.attachment(KEY, "file.jpg", SESSION, Duration.ofMinutes(5)).url();
        String second = signer.attachment(KEY, "file.jpg", SESSION, Duration.ofMinutes(5)).url();
        assertNotEquals(first, second);
        assertTrue(first.matches(".*&j=[A-Za-z0-9_-]{22}&s=.*"));
    }

    private static WorkerGatewaySigner signer(String baseUrl, Instant now, boolean production) {
        return new WorkerGatewaySigner(baseUrl, "file.eqmemory.cn", "k1", SECRET, production,
                Clock.fixed(now, ZoneOffset.UTC), () -> "AAECAwQFBgcICQoLDA0ODw");
    }

    private static byte[] secretBytes() {
        byte[] secret = new byte[32];
        for (int i = 0; i < secret.length; i++) secret[i] = (byte) (i + 1);
        return secret;
    }
}
