package com.eypasoft.euframe.oauth;

import com.eypasoft.euframe.common.security.ClientIpResolver;
import com.eypasoft.euframe.common.utils.RateLimiter;
import com.eypasoft.euframe.user.api.ApplicationTokenAccess;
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
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/oauth")
public class OAuthController {
    private final ApplicationTokenAccess applications;
    private final RateLimiter limiter;
    private final ClientIpResolver ips;

    OAuthController(ApplicationTokenAccess applications, RateLimiter limiter, ClientIpResolver ips) {
        this.applications = applications;
        this.limiter = limiter;
        this.ips = ips;
    }

    @PostMapping(value = "/token", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<Map<String, Object>> token(@RequestParam MultiValueMap<String, String> values, HttpServletRequest request) {
        preflight(values, request);
        String grant = required(values, "grant_type");
        if (!"client_credentials".equals(grant)) throw new OAuthError(HttpStatus.BAD_REQUEST, "unsupported_grant_type");
        var result = applicationToken(values, request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header(HttpHeaders.PRAGMA, "no-cache").body(result);
    }

    @PostMapping(value = "/revoke", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<Void> revoke(@RequestParam MultiValueMap<String, String> values, HttpServletRequest request) {
        preflight(values, request);
        String token = required(values, "token");
        var client = basic(request, values);
        if (!applications.revoke(client.id(), client.secret(), token)) throw OAuthError.invalidClient();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).build();
    }

    private Map<String, Object> applicationToken(MultiValueMap<String, String> values, HttpServletRequest request) {
        var client = basic(request, values);
        String scope = values.getFirst("scope");
        if (scope != null && !ApplicationTokenAccess.SCOPE.equals(scope)) throw new OAuthError(HttpStatus.BAD_REQUEST, "invalid_scope");
        String token = applications.issue(client.id(), client.secret()).orElseThrow(OAuthError::invalidClient);
        return Map.of("access_token", token, "token_type", "Bearer", "expires_in", ApplicationTokenAccess.ACCESS_SECONDS,
                "scope", ApplicationTokenAccess.SCOPE);
    }

    private record BasicClient(UUID id, String secret) {
        @Override public String toString() { return "BasicClient[id=" + id + "]"; }
    }

    private static BasicClient basic(HttpServletRequest request, MultiValueMap<String, String> values) {
        if (values.containsKey("client_id")) throw OAuthError.invalidRequest();
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null || header.length() > 512 || !header.regionMatches(true, 0, "Basic ", 0, 6)) throw OAuthError.invalidClient();
        try {
            String credentials = new String(Base64.getDecoder().decode(header.substring(6)), StandardCharsets.US_ASCII);
            int delimiter = credentials.indexOf(':');
            if (delimiter != 36 || credentials.length() != 36 + 1 + 47) throw OAuthError.invalidClient();
            return new BasicClient(UUID.fromString(credentials.substring(0, delimiter)), credentials.substring(delimiter + 1));
        } catch (IllegalArgumentException invalid) {
            throw OAuthError.invalidClient();
        }
    }

    private void preflight(MultiValueMap<String, String> values, HttpServletRequest request) {
        if (request.getQueryString() != null || values.containsKey("client_secret")) throw OAuthError.invalidRequest();
        unique(values);
        if (!limiter.tryAcquire("oauth:token:" + ips.resolve(request), 120, 60)) throw new OAuthError(HttpStatus.TOO_MANY_REQUESTS, "temporarily_unavailable");
    }

    private static void unique(MultiValueMap<String, String> values) {
        if (values.values().stream().anyMatch(items -> items.size() != 1)) throw OAuthError.invalidRequest();
    }

    private static String required(MultiValueMap<String, String> values, String key) {
        String value = values.getFirst(key);
        if (value == null || value.isBlank() || value.length() > 4096) throw OAuthError.invalidRequest();
        return value;
    }
}
