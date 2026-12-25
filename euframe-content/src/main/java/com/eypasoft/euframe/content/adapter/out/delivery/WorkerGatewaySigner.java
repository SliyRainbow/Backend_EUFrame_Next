package com.eypasoft.euframe.content.adapter.out.delivery;

import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Issues media gateway v2 links: one object, one browser session, a short lifetime.
 *
 * <p>The protocol signs canonical v2/v3 claims verified by the external edge media gateway Worker
 * (sharing the static test vector in {@code WorkerGatewaySignerTest}). The HMAC secret
 * never leaves the server.</p>
 */
public final class WorkerGatewaySigner {

    private static final String SIGNATURE_DOMAIN = "EUFRAME-MEDIA-V2";
    private static final String DOWNLOAD_SIGNATURE_DOMAIN = "EUFRAME-MEDIA-DOWNLOAD-V3";
    private static final SecureRandom DOWNLOAD_RANDOM = new SecureRandom();
    private static final String SESSION_DOMAIN = "EUFRAME-MEDIA-SESSION-V1";
    private static final String OPEN_DOMAIN = "EUFRAME-MEDIA-OPEN-V1";
    private static final int MAX_KEY_BYTES = 1024;
    private static final int MAX_FILENAME_LENGTH = 240;
    private static final Pattern KEY_ID = Pattern.compile("[A-Za-z0-9_-]{1,32}");
    private static final Pattern STANDARD_BASE64 = Pattern.compile("[A-Za-z0-9+/]+={0,2}");
    private static final Base64.Encoder BASE64_URL = Base64.getUrlEncoder().withoutPadding();

    /**
     * 无 Cookie 跨端访问域绑定摘要常量（与边缘网关 Worker 的 {@code OPEN_BINDING} 字节级严格一致）。
     *
     * <p>由于该值使用独立前缀域 {@code EUFRAME-MEDIA-OPEN-V1} 经 SHA-256 派生并纳入 HMAC-SHA256 签名载荷，
     * 无法与同站 {@code EUFRAME-MEDIA-SESSION-V1} 会话绑定碰撞，亦无法在缺少网关主密钥的情况下由客户端篡改切换。</p>
     */
    public static final String OPEN_BINDING = sha256Base64Url(OPEN_DOMAIN);

    private final String baseUrl;
    private final String audience;
    private final String keyId;
    private final byte[] secret;
    private final Clock clock;
    private final Supplier<String> downloadNonce;

    /**
     * @param baseUrl  the gateway origin that browsers reach directly
     * @param audience the gateway's own host, the {@code MEDIA_GATEWAY_AUDIENCE} of the Worker
     */
    public WorkerGatewaySigner(
            String baseUrl,
            String audience,
            String keyId,
            String encodedSecret,
            boolean production,
            Clock clock
    ) {
        this(baseUrl, audience, keyId, encodedSecret, production, clock, () -> {
            byte[] nonce = new byte[16];
            DOWNLOAD_RANDOM.nextBytes(nonce);
            return BASE64_URL.encodeToString(nonce);
        });
    }

    WorkerGatewaySigner(String baseUrl, String audience, String keyId, String encodedSecret,
                        boolean production, Clock clock, Supplier<String> downloadNonce) {
        this.audience = requireText(audience, "workerGatewayAudience").toLowerCase(java.util.Locale.ROOT);
        this.baseUrl = validateBaseUrl(baseUrl, this.audience, production);
        this.keyId = requireText(keyId, "workerGatewayKeyId");
        if (!KEY_ID.matcher(this.keyId).matches()) throw new IllegalStateException("workerGatewayKeyId is invalid");
        this.secret = decodeSecret(encodedSecret);
        this.clock = clock;
        this.downloadNonce = downloadNonce;
    }

    /**
     * An inline link. Its expiry is rounded up to a whole {@code step} so the same browser gets the
     * same URL for a while and can reuse what it already downloaded; it stays valid for at least
     * {@code minimum}.
     */
    public MediaDeliveryPort.AccessGrant inline(
            String storageKey, MediaDeliveryPort.BrowserSession session, Duration minimum, Duration step
    ) {
        long now = clock.instant().getEpochSecond();
        long stepSeconds = Math.max(1, step.toSeconds());
        long expires = Math.floorDiv(now, stepSeconds) * stepSeconds + stepSeconds + minimum.toSeconds();
        return link(storageKey, binding(session), expires, null, null);
    }

    /** A download link: saved under {@code filename}, usable for {@code lifetime}. */
    public MediaDeliveryPort.AccessGrant attachment(
            String storageKey, String filename, MediaDeliveryPort.BrowserSession session, Duration lifetime
    ) {
        long expires = clock.instant().getEpochSecond() + lifetime.toSeconds();
        return link(storageKey, binding(session), expires, normalizedFilename(filename), downloadNonce.get());
    }

    /**
     * 面向已认证开放 API 客户端及受控跨源开发端签发的短效免 Cookie 在线预览网关链接。
     */
    public MediaDeliveryPort.AccessGrant openInline(String storageKey, Duration minimum, Duration step) {
        long now = clock.instant().getEpochSecond();
        long stepSeconds = Math.max(1, step.toSeconds());
        long expires = Math.floorDiv(now, stepSeconds) * stepSeconds + stepSeconds + minimum.toSeconds();
        return link(storageKey, OPEN_BINDING, expires, null, null);
    }

    /**
     * 面向已认证开放 API 客户端及受控跨源开发端签发的短效免 Cookie 下载网关链接（仍携带随机 Nonce 由边缘 Durable Object 核销）。
     */
    public MediaDeliveryPort.AccessGrant openAttachment(String storageKey, String filename, Duration lifetime) {
        long expires = clock.instant().getEpochSecond() + lifetime.toSeconds();
        return link(storageKey, OPEN_BINDING, expires, normalizedFilename(filename), downloadNonce.get());
    }

    /** The value a link carries for the browser that holds this session cookie. */
    static String binding(MediaDeliveryPort.BrowserSession session) {
        return sha256Base64Url(SESSION_DOMAIN + "\n" + session.value());
    }

    private static String sha256Base64Url(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8));
            return BASE64_URL.encodeToString(digest);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private MediaDeliveryPort.AccessGrant link(
            String storageKey, String binding, long expires, String filename, String nonce
    ) {
        byte[] keyBytes = requireText(storageKey, "media object key").getBytes(StandardCharsets.UTF_8);
        if (keyBytes.length > MAX_KEY_BYTES) throw new IllegalArgumentException("Media object key length is invalid");
        String path = "/v2/o/" + BASE64_URL.encodeToString(keyBytes);
        String input = String.join("\n", filename == null ? SIGNATURE_DOMAIN : DOWNLOAD_SIGNATURE_DOMAIN,
                audience, path, Long.toString(expires), binding,
                filename == null ? "inline" : "attachment", filename == null ? "" : filename);
        if (filename != null) {
            if (nonce == null || !nonce.matches("[A-Za-z0-9_-]{22}")) {
                throw new IllegalStateException("Download nonce must contain 128 random bits");
            }
            input += "\n" + nonce;
        }
        String signature = BASE64_URL.encodeToString(hmac(input));

        StringBuilder url = new StringBuilder(baseUrl).append(path)
                .append("?e=").append(expires).append("&b=").append(binding).append("&k=").append(keyId);
        if (filename != null) {
            url.append("&d=1&n=").append(BASE64_URL.encodeToString(filename.getBytes(StandardCharsets.UTF_8)));
            url.append("&j=").append(nonce);
        }
        url.append("&s=").append(signature);
        return new MediaDeliveryPort.AccessGrant(url.toString(), Instant.ofEpochSecond(expires));
    }

    private byte[] hmac(String signingInput) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("HMAC-SHA256 is unavailable", exception);
        }
    }

    private static String normalizedFilename(String filename) {
        String cleaned = filename == null ? "" : filename.replaceAll("[\\p{Cntrl}]", "").trim();
        String normalized = cleaned.isEmpty() ? "download" : cleaned;
        return normalized.substring(0, Math.min(normalized.length(), MAX_FILENAME_LENGTH));
    }

    private static String validateBaseUrl(String value, String audience, boolean production) {
        String base = requireText(value, "delivery base URL");
        URI uri;
        try {
            uri = URI.create(base);
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("The gateway base URL is invalid", exception);
        }
        boolean allowedScheme = "https".equalsIgnoreCase(uri.getScheme())
                || (!production && "http".equalsIgnoreCase(uri.getScheme()));
        if (!allowedScheme || uri.getHost() == null) {
            throw new IllegalStateException("The gateway base URL must use HTTPS in production");
        }
        if (uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                || !(uri.getPath().isEmpty() || "/".equals(uri.getPath()))) {
            throw new IllegalStateException("The gateway base URL must be an origin");
        }
        if (!audience.equals(uri.getAuthority().toLowerCase(java.util.Locale.ROOT))) {
            throw new IllegalStateException("workerGatewayAudience must equal the gateway host (including port)");
        }
        return uri.getScheme().toLowerCase(java.util.Locale.ROOT) + "://" + uri.getAuthority();
    }

    private static byte[] decodeSecret(String value) {
        String encoded = requireText(value, "workerGatewayTokenSecret");
        if (!STANDARD_BASE64.matcher(encoded).matches()) {
            throw new IllegalStateException("workerGatewayTokenSecret must be standard Base64");
        }
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(encoded);
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("workerGatewayTokenSecret must be standard Base64", exception);
        }
        String canonical = Base64.getEncoder().encodeToString(decoded).replaceFirst("=+$", "");
        if (decoded.length < 32 || !canonical.equals(encoded.replaceFirst("=+$", ""))) {
            throw new IllegalStateException("workerGatewayTokenSecret must encode at least 32 random bytes");
        }
        return decoded;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalStateException(name + " is required");
        return value.trim();
    }
}
