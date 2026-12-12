package com.eypasoft.euframe.oauth;

import com.eypasoft.euframe.common.security.ClientIpResolver;
import com.eypasoft.euframe.common.utils.RateLimiter;
import com.eypasoft.euframe.user.api.OAuthProtocolAccess;
import com.eypasoft.euframe.user.api.OAuthProtocolAccess.ClientAuthentication;
import com.eypasoft.euframe.user.api.OAuthProtocolAccess.CodeExchangeCommand;
import com.eypasoft.euframe.user.api.OAuthProtocolAccess.ProtocolRejectionException;
import com.eypasoft.euframe.user.api.OAuthProtocolAccess.RefreshGrantCommand;
import com.eypasoft.euframe.user.api.OAuthProtocolAccess.TokenPair;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 标准 OAuth 2.0 协议端点（RFC 6749 / RFC 7636 PKCE / RFC 7009 令牌吊销）。
 *
 * <p>支持机密客户端（HTTP Basic {@code client_id:client_secret} + PKCE）与公开客户端（表单 {@code client_id} + PKCE），
 * 严禁同时混用两种客户端认证方式或在 URL 查询串、表单中明文传递 {@code client_secret}。</p>
 */
@RestController
@RequestMapping("/api/oauth")
public class OAuthController {

    private static final int SECRET_WIRE_LENGTH = 4 + 43;

    private final OAuthProtocolAccess oauth;
    private final RateLimiter limiter;
    private final ClientIpResolver ips;

    public OAuthController(OAuthProtocolAccess oauth, RateLimiter limiter, ClientIpResolver ips) {
        this.oauth = oauth;
        this.limiter = limiter;
        this.ips = ips;
    }

    @PostMapping(value = "/token", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> token(@RequestParam MultiValueMap<String, String> values, HttpServletRequest request) {
        preflight(values, request);
        String grant = required(values, "grant_type");
        ClientAuthentication client = extractClientAuthentication(request, values);
        try {
            TokenPair issued = switch (grant) {
                case "authorization_code" -> oauth.exchangeAuthorizationCode(new CodeExchangeCommand(
                        client,
                        required(values, "code"),
                        required(values, "redirect_uri"),
                        required(values, "code_verifier"),
                        optional(values, "scope")));
                case "refresh_token" -> oauth.refreshAccessToken(new RefreshGrantCommand(
                        client,
                        required(values, "refresh_token"),
                        optional(values, "scope")));
                default -> throw new OAuthError(HttpStatus.BAD_REQUEST, "unsupported_grant_type");
            };
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("access_token", issued.accessToken());
            body.put("refresh_token", issued.refreshToken());
            body.put("token_type", "Bearer");
            body.put("expires_in", issued.expiresIn());
            body.put("scope", issued.scope());
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .header(HttpHeaders.PRAGMA, "no-cache")
                    .body(body);
        } catch (ProtocolRejectionException rejected) {
            throw toOAuthError(rejected);
        }
    }

    @PostMapping(value = "/revoke", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<Void> revoke(@RequestParam MultiValueMap<String, String> values, HttpServletRequest request) {
        preflight(values, request);
        String token = required(values, "token");
        optional(values, "token_type_hint");
        ClientAuthentication client = extractClientAuthentication(request, values);
        try {
            oauth.revokeToken(client, token);
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .header(HttpHeaders.PRAGMA, "no-cache")
                    .build();
        } catch (ProtocolRejectionException rejected) {
            throw toOAuthError(rejected);
        }
    }

    private static ClientAuthentication extractClientAuthentication(
            HttpServletRequest request,
            MultiValueMap<String, String> values
    ) {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        boolean hasBasicHeader = header != null && !header.isBlank();
        boolean hasFormClientId = values.containsKey("client_id");
        // RFC 6749 §2.3：单次请求严禁混用多种客户端身份认证机制。
        if (hasBasicHeader && hasFormClientId) {
            throw OAuthError.invalidRequest();
        }
        if (hasBasicHeader) {
            if (header.length() > 512 || !header.regionMatches(true, 0, "Basic ", 0, 6)) {
                throw OAuthError.invalidClient();
            }
            try {
                String credentials = new String(Base64.getDecoder().decode(header.substring(6).trim()), StandardCharsets.US_ASCII);
                int delimiter = credentials.indexOf(':');
                if (delimiter != 36 || credentials.length() != 36 + 1 + SECRET_WIRE_LENGTH) {
                    throw OAuthError.invalidClient();
                }
                UUID clientId = UUID.fromString(credentials.substring(0, delimiter));
                String secret = credentials.substring(delimiter + 1);
                return new ClientAuthentication(clientId, secret);
            } catch (IllegalArgumentException malformed) {
                throw OAuthError.invalidClient();
            }
        }
        if (hasFormClientId) {
            String rawId = required(values, "client_id");
            try {
                return new ClientAuthentication(UUID.fromString(rawId), null);
            } catch (IllegalArgumentException malformed) {
                throw OAuthError.invalidClient();
            }
        }
        throw OAuthError.invalidClient();
    }

    private void preflight(MultiValueMap<String, String> values, HttpServletRequest request) {
        if (request.getQueryString() != null || values.containsKey("client_secret")) {
            throw OAuthError.invalidRequest();
        }
        unique(values);
        if (!limiter.tryAcquire("oauth:token:" + ips.resolve(request), 120, 60)) {
            throw new OAuthError(HttpStatus.TOO_MANY_REQUESTS, "temporarily_unavailable");
        }
    }

    private static void unique(MultiValueMap<String, String> values) {
        if (values.values().stream().anyMatch(items -> items.size() != 1)) {
            throw OAuthError.invalidRequest();
        }
    }

    private static String required(MultiValueMap<String, String> values, String key) {
        String value = values.getFirst(key);
        if (value == null || value.isBlank() || value.length() > 4096) {
            throw OAuthError.invalidRequest();
        }
        return value;
    }

    private static String optional(MultiValueMap<String, String> values, String key) {
        String value = values.getFirst(key);
        if (value != null && value.length() > 1024) {
            throw OAuthError.invalidRequest();
        }
        return value;
    }

    private static OAuthError toOAuthError(ProtocolRejectionException exception) {
        return switch (exception.errorCode()) {
            case INVALID_CLIENT -> OAuthError.invalidClient();
            case INVALID_REQUEST -> OAuthError.invalidRequest();
            case INVALID_GRANT -> new OAuthError(HttpStatus.BAD_REQUEST, "invalid_grant");
            case INVALID_SCOPE -> new OAuthError(HttpStatus.BAD_REQUEST, "invalid_scope");
        };
    }
}
