package com.eypasoft.euframe.user.identity.adapter.out.oauth;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider.QqOAuthSettings;
import com.eypasoft.euframe.user.identity.application.port.out.QqIdentityProvider;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/** QQ's documented token and JSON identity protocol; credentials never leave the fixed provider origin. */
@Component
public final class QqHttpIdentityProvider implements QqIdentityProvider {
    static final int MAX_RESPONSE_BYTES = 16 * 1024;
    private static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration DEFAULT_CALL_TIMEOUT = Duration.ofSeconds(12);
    private final ObjectMapper json;
    private final URI endpoint;
    private final HttpClient http;
    private final Duration callTimeout;

    @Autowired
    public QqHttpIdentityProvider(ObjectMapper json) {
        this(json, URI.create("https://graph.qq.com/"),
                HttpClient.newBuilder()
                        .connectTimeout(DEFAULT_CONNECT_TIMEOUT)
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build(),
                DEFAULT_CALL_TIMEOUT);
    }

    QqHttpIdentityProvider(ObjectMapper json, URI endpoint, HttpClient http, Duration callTimeout) {
        if (http.followRedirects() != HttpClient.Redirect.NEVER) {
            throw new IllegalArgumentException("QQ identity HTTP client must not follow redirects");
        }
        this.json = json.rebuild().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
        this.endpoint = endpoint;
        this.http = http;
        this.callTimeout = callTimeout;
    }

    @Override
    public String exchangeCode(QqOAuthSettings settings, String code) {
        URI tokenUri = uri("oauth2.0/token",
                "grant_type", "authorization_code",
                "client_id", settings.appId(),
                "client_secret", settings.appKey(),
                "code", code,
                "redirect_uri", settings.redirectUri());
        String token = tokenFrom(get(tokenUri));
        String body = get(uri("oauth2.0/me",
                "access_token", token,
                "fmt", "json"));
        try {
            var identity = json.readTree(body);
            String openId = identity.path("openid").asString();
            if (!settings.appId().equals(identity.path("client_id").asString())
                    || !identity.path("openid").isString() || !openId.matches("[A-Za-z0-9_-]{1,256}")
                    || identity.has("error")) throw authError();
            return openId;
        } catch (Exception failure) {
            throw authError();
        }
    }

    private URI uri(String path, String... pairs) {
        StringBuilder query = new StringBuilder();
        for (int i = 0; i < pairs.length; i += 2) {
            if (i > 0) query.append('&');
            query.append(encode(pairs[i])).append('=').append(encode(pairs[i + 1]));
        }
        return URI.create(endpoint.resolve(path) + "?" + query);
    }

    private String get(URI uri) {
        try {
            HttpRequest request = HttpRequest.newBuilder(uri).timeout(callTimeout).GET().build();
            HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream body = response.body()) {
                int status = response.statusCode();
                long contentLength = response.headers().firstValueAsLong("Content-Length").orElse(-1L);
                if (status < 200 || status >= 300 || contentLength > MAX_RESPONSE_BYTES) throw authError();
                byte[] bytes = body.readNBytes(MAX_RESPONSE_BYTES + 1);
                if (bytes.length > MAX_RESPONSE_BYTES) throw authError();
                return new String(bytes, StandardCharsets.UTF_8);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw authError();
        } catch (BusinessException failure) {
            throw failure;
        } catch (Exception failure) {
            // Do not attach the URL, provider response or exception: those can contain credentials.
            throw authError();
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String tokenFrom(String response) {
        String token = null;
        try {
            for (String part : response.split("&")) {
                int separator = part.indexOf('=');
                if (separator <= 0) continue;
                String name = URLDecoder.decode(part.substring(0, separator), StandardCharsets.UTF_8);
                if ("error".equals(name) || "error_description".equals(name)) throw authError();
                if (!"access_token".equals(name)) continue;
                if (token != null) throw authError();
                token = URLDecoder.decode(part.substring(separator + 1), StandardCharsets.UTF_8);
            }
            if (token == null || !token.matches("[A-Za-z0-9+/_=-]{1,2048}")) throw authError();
            return token;
        } catch (IllegalArgumentException failure) {
            throw authError();
        }
    }

    private static BusinessException authError() {
        return new BusinessException("QQ 登录验证失败，请重试");
    }
}
