package com.eypasoft.euframe.content.adapter.out.delivery;

import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/** Issues Worker media-gateway v1 tokens without exposing the HMAC secret outside the server. */
public final class WorkerGatewaySigner {

    static final Duration PREVIEW_TTL = Duration.ofHours(1);
    static final Duration DOWNLOAD_TTL = Duration.ofMinutes(5);
    private static final String VERSION = "v1";
    private static final int MAX_KEY_BYTES = 1024;
    private static final int MAX_FILENAME_LENGTH = 240;
    private static final Pattern KEY_ID = Pattern.compile("[A-Za-z0-9_-]{1,32}");
    private static final Pattern STANDARD_BASE64 = Pattern.compile("[A-Za-z0-9+/]+={0,2}");

    private final URI baseUrl;
    private final String audience;
    private final String keyId;
    private final byte[] secret;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public WorkerGatewaySigner(
            String baseUrl,
            String audience,
            String keyId,
            String encodedSecret,
            boolean production,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.baseUrl = validateBaseUrl(baseUrl, production);
        this.audience = requireText(audience, "MEDIA_GATEWAY_AUDIENCE").toLowerCase();
        if (!this.audience.equals(this.baseUrl.getAuthority().toLowerCase())) {
            throw new IllegalStateException("MEDIA_GATEWAY_AUDIENCE must equal the gateway host (including port)");
        }
        this.keyId = requireText(keyId, "MEDIA_GATEWAY_TOKEN_KID");
        if (!KEY_ID.matcher(this.keyId).matches()) {
            throw new IllegalStateException("MEDIA_GATEWAY_TOKEN_KID is invalid");
        }
        this.secret = decodeSecret(encodedSecret);
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    public MediaDeliveryPort.AccessGrant issue(
            String storageKey,
            String filename,
            MediaDeliveryPort.Disposition disposition
    ) {
        byte[] keyBytes = requireText(storageKey, "media object key").getBytes(StandardCharsets.UTF_8);
        if (keyBytes.length > MAX_KEY_BYTES) {
            throw new IllegalArgumentException("Media object key length is invalid");
        }
        String path = "/v1/o/" + Base64.getUrlEncoder().withoutPadding().encodeToString(keyBytes);
        Instant issuedAt = clock.instant().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        Duration ttl = disposition == MediaDeliveryPort.Disposition.ATTACHMENT ? DOWNLOAD_TTL : PREVIEW_TTL;
        Instant expiresAt = issuedAt.plus(ttl);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("aud", audience);
        payload.put("path", path);
        payload.put("key", storageKey);
        payload.put("cap", "read");
        payload.put("disp", disposition == MediaDeliveryPort.Disposition.ATTACHMENT ? "attachment" : "inline");
        payload.put("filename", normalizedFilename(filename));
        payload.put("iat", issuedAt.getEpochSecond());
        payload.put("exp", expiresAt.getEpochSecond());

        String payloadPart = base64Url(json(payload));
        String signingInput = VERSION + "." + keyId + "." + payloadPart;
        String token = signingInput + "." + base64Url(hmac(signingInput));
        String url = baseUrl + path + "?token=" + URLEncoder.encode(token, StandardCharsets.UTF_8);
        return new MediaDeliveryPort.AccessGrant(url, expiresAt);
    }

    private byte[] json(Map<String, Object> payload) {
        try {
            return objectMapper.writeValueAsBytes(payload);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Unable to serialize media gateway token", exception);
        }
    }

    private byte[] hmac(String signingInput) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(signingInput.getBytes(StandardCharsets.US_ASCII));
        } catch (java.security.GeneralSecurityException exception) {
            throw new IllegalStateException("HMAC-SHA256 is unavailable", exception);
        }
    }

    private static String base64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String normalizedFilename(String filename) {
        String normalized = filename == null || filename.isBlank() ? "download" : filename;
        return normalized.substring(0, Math.min(normalized.length(), MAX_FILENAME_LENGTH));
    }

    private static URI validateBaseUrl(String value, boolean production) {
        URI uri;
        try {
            uri = URI.create(requireText(value, "MEDIA_GATEWAY_BASE_URL"));
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("MEDIA_GATEWAY_BASE_URL is invalid", exception);
        }
        boolean allowedScheme = "https".equalsIgnoreCase(uri.getScheme())
                || (!production && "http".equalsIgnoreCase(uri.getScheme()));
        if (!allowedScheme || uri.getHost() == null) {
            throw new IllegalStateException("MEDIA_GATEWAY_BASE_URL must use HTTPS in production");
        }
        if (uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                || !(uri.getPath().isEmpty() || "/".equals(uri.getPath()))) {
            throw new IllegalStateException("MEDIA_GATEWAY_BASE_URL must be an origin without path, query, or credentials");
        }
        return URI.create(uri.getScheme().toLowerCase() + "://" + uri.getAuthority());
    }

    private static byte[] decodeSecret(String value) {
        String encoded = requireText(value, "MEDIA_GATEWAY_TOKEN_SECRET");
        if (!STANDARD_BASE64.matcher(encoded).matches()) {
            throw new IllegalStateException("MEDIA_GATEWAY_TOKEN_SECRET must be standard Base64");
        }
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(encoded);
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("MEDIA_GATEWAY_TOKEN_SECRET must be standard Base64", exception);
        }
        String canonical = Base64.getEncoder().encodeToString(decoded).replaceFirst("=+$", "");
        if (decoded.length < 32 || !canonical.equals(encoded.replaceFirst("=+$", ""))) {
            throw new IllegalStateException("MEDIA_GATEWAY_TOKEN_SECRET must encode at least 32 random bytes");
        }
        return decoded;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " is required");
        return value.trim();
    }
}
