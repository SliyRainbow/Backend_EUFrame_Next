package com.eypasoft.euframe.security;

import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.common.security.MediaTicketContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.UnsupportedJwtException;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

@Component
public class JwtUtil {

    public static final String ACCESS_SCOPE = "access";
    public static final String WEBSOCKET_SCOPE = "ws";
    private static final ObjectMapper HEADER_MAPPER = new ObjectMapper();

    @Value("${jwt.secret}")
    private String secretKey;

    @Value("${jwt.expiration}")
    private long expirationTime;

    @Value("${jwt.issuer}")
    private String issuer;

    @Value("${jwt.audience}")
    private String audience;

    private SecretKey key;
    private JwtParser parser;

    public JwtUtil() {
    }

    @Autowired
    public JwtUtil(
            @Value("${jwt.secret}") String secretKey,
            @Value("${jwt.expiration}") long expirationTime,
            @Value("${jwt.issuer}") String issuer,
            @Value("${jwt.audience}") String audience
    ) {
        this.secretKey = secretKey;
        this.expirationTime = expirationTime;
        this.issuer = issuer;
        this.audience = audience;
        init();
    }

    @PostConstruct
    public void init() {
        if (issuer == null || issuer.isBlank()) throw new IllegalStateException("jwt.issuer must not be blank");
        if (audience == null || audience.isBlank()) throw new IllegalStateException("jwt.audience must not be blank");
        if (expirationTime <= 0) throw new IllegalStateException("jwt.expiration must be positive");
        this.key = Keys.hmacShaKeyFor(secretKey.getBytes(StandardCharsets.UTF_8));
        this.parser = Jwts.parser()
                .verifyWith(key)
                // All EUFrame tickets are uncompressed JWS. Never resolve an input-selected decompressor.
                .zip().clear().and()
                .requireIssuer(issuer)
                .requireAudience(audience)
                .build();
    }

    /**
     * 生成正式 token。
     * jti（JWT ID）是每个 token 的唯一标识——logout 时把 jti 写进 Redis blacklist，
     * 后续任何带这个 jti 的请求都会被 Filter 拒绝，达到"服务端吊销"的效果。
     */
    public String generateToken(Long userId, long tokenVersion) {
        return generateToken(userId, tokenVersion, null);
    }

    public String generateToken(Long userId, long tokenVersion, Long sessionId) {
        return accessToken(userId, tokenVersion, sessionId, ACCESS_SCOPE, expirationTime);
    }

    public static final String NATIVE_SCOPE = "site:user";
    public static final int NATIVE_LIFETIME_SECONDS = 900;

    /** Native clients receive short-lived access after first-party password authentication. */
    public String generateNativeToken(long userId, long tokenVersion, long sessionId) {
        return accessToken(userId, tokenVersion, sessionId, NATIVE_SCOPE, NATIVE_LIFETIME_SECONDS * 1000L);
    }

    public static final String MEDIA_SCOPE = "media:read";
    public static final int MEDIA_LIFETIME_SECONDS = 300;

    /** A ticket is restricted to one local object, disposition and originating native session. */
    public String generateMediaTicket(AuthenticatedAccount viewer, MediaTicketContext media) {
        if (!viewer.isNativeClient() || viewer.getSessionId() == null) throw new IllegalArgumentException("Native session required");
        Instant now = Instant.now();
        return Jwts.builder().subject(Long.toString(viewer.getId())).issuer(issuer).audience().add(audience).and()
                .id(UUID.randomUUID().toString()).claim("userId", viewer.getId()).claim("tokenVersion", viewer.getTokenVersion())
                .claim("sid", viewer.getSessionId()).claim("scope", MEDIA_SCOPE).claim("asset", media.assetId())
                .claim("disposition", media.disposition()).claim("article", media.articleId())
                .issuedAt(toDate(now)).expiration(toDate(now.plusSeconds(MEDIA_LIFETIME_SECONDS)))
                .signWith(key, Jwts.SIG.HS256).compact();
    }

    private String accessToken(Long userId, long tokenVersion, Long sessionId, String scope, long lifetimeMillis) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .issuer(issuer)
                .audience().add(audience).and()
                .id(UUID.randomUUID().toString())     // jti
                .claim("userId", userId)
                .claim("tokenVersion", tokenVersion)
                .claim("scope", scope)
                .claim("sid", sessionId)
                .issuedAt(toDate(now))
                .expiration(toDate(now.plusMillis(lifetimeMillis)))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }

    /**
     * 短期 ticket：用于浏览器无法发 HttpOnly cookie 的场景，主要是 WebSocket
     * STOMP 子协议的 Authorization 头。
     *
     * 寿命固定 5 分钟——足够建立连接，但即使被 XSS 偷走也只能在很短窗口内冒用。
     */
    public String generateShortLivedTicket(Long userId, long tokenVersion) {
        return generateShortLivedTicket(userId, tokenVersion, null);
    }

    public String generateShortLivedTicket(Long userId, long tokenVersion, Long sessionId) {
        long fiveMinutes = 5L * 60 * 1000;
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .issuer(issuer)
                .audience().add(audience).and()
                .id(UUID.randomUUID().toString())     // jti
                .claim("userId", userId)
                .claim("tokenVersion", tokenVersion)
                .claim("scope", WEBSOCKET_SCOPE)
                .claim("sid", sessionId)
                .issuedAt(toDate(now))
                .expiration(toDate(now.plusMillis(fiveMinutes)))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }

    public Long extractUserId(String token) {
        return extractClaims(token).get("userId", Long.class);
    }

    public long extractTokenVersion(String token) {
        Number version = extractClaims(token).get("tokenVersion", Number.class);
        return version == null ? -1L : version.longValue();
    }

    public String extractScope(String token) {
        return extractClaims(token).get("scope", String.class);
    }

    /** 提取 jti（JWT 唯一标识），用于黑名单查询 / 写入。 */
    public String extractJti(String token) {
        return extractClaims(token).getId();
    }

    /** 提取过期时间（毫秒时间戳），用于黑名单条目的 TTL：黑名单只需活到 token 过期。 */
    public long extractExpirationMillis(String token) {
        var exp = extractClaims(token).getExpiration();
        return exp != null ? exp.toInstant().toEpochMilli() : 0;
    }

    /**
     * 提取签发时间（毫秒时间戳）。
     * 用于"改密码后吊销该用户全部 token"——把改密时间写进 Redis，filter 里把
     * 任何 iat &lt; 改密时间 的 token 一律拒绝，无需逐个 token 加黑名单。
     */
    public long extractIssuedAtMillis(String token) {
        var iat = extractClaims(token).getIssuedAt();
        return iat != null ? iat.toInstant().toEpochMilli() : 0;
    }

    private Claims extractClaims(String token) {
        String raw = token.startsWith("Bearer ") ? token.substring(7) : token;
        rejectCompressedHeader(raw);
        return parser.parseSignedClaims(raw).getPayload();
    }

    private static void rejectCompressedHeader(String raw) {
        int dot = raw.indexOf('.');
        if (dot <= 0) return;
        try {
            byte[] decoded = Base64.getUrlDecoder().decode(raw.substring(0, dot));
            JsonNode header = HEADER_MAPPER.readTree(decoded);
            if (header != null && header.isObject() && (header.has("zip") || header.has("calg"))) {
                throw new UnsupportedJwtException("Compressed tokens are not supported");
            }
        } catch (UnsupportedJwtException unsupported) {
            throw unsupported;
        } catch (Exception ignored) {
            // Malformed header; let JJWT parser throw its standard JwtException.
        }
    }

    private static java.util.Date toDate(Instant instant) {
        return java.util.Date.from(instant);
    }

    /** Verify the signature and standard claims once for the HTTP authentication path. */
    public VerifiedToken verifyToken(String token) {
        Claims claims = extractClaims(token);
        Number version = claims.get("tokenVersion", Number.class);
        var issuedAt = claims.getIssuedAt();
        return new VerifiedToken(claims.get("userId", Long.class),
                version == null ? -1 : version.longValue(), claims.get("scope", String.class),
                claims.getId(), issuedAt == null ? 0 : issuedAt.toInstant().toEpochMilli(), claims.get("sid", Long.class),
                mediaContext(claims));
    }

    private static MediaTicketContext mediaContext(Claims claims) {
        if (!MEDIA_SCOPE.equals(claims.get("scope", String.class))) return null;
        Long id = claims.get("asset", Long.class);
        if (id == null) throw new IllegalArgumentException("Missing media asset scope");
        return new MediaTicketContext(id, claims.get("disposition", String.class), claims.get("article", Long.class));
    }

    public record VerifiedToken(Long userId, long tokenVersion, String scope, String jti, long issuedAtMillis,
                                Long sessionId, MediaTicketContext media) {
        public VerifiedToken(Long userId, long tokenVersion, String scope, String jti, long issuedAtMillis, Long sessionId) {
            this(userId, tokenVersion, scope, jti, issuedAtMillis, sessionId, null);
        }
        public VerifiedToken(Long userId, long tokenVersion, String scope, String jti, long issuedAtMillis) {
            this(userId, tokenVersion, scope, jti, issuedAtMillis, null);
        }
    }
}
