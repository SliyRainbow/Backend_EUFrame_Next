package com.eypasoft.euframe.user.identity.adapter.out.oauth;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider.QqOAuthSettings;
import com.eypasoft.euframe.user.identity.application.port.out.QqIdentityProvider;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.ObjectMapper;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/** QQ's documented token and JSON identity protocol; credentials never leave the fixed provider origin. */
@Component
public final class QqHttpIdentityProvider implements QqIdentityProvider {
    static final int MAX_RESPONSE_BYTES = 16 * 1024;
    private final ObjectMapper json;
    private final HttpUrl endpoint;
    private final OkHttpClient http;

    @Autowired
    public QqHttpIdentityProvider(ObjectMapper json) {
        this(json, HttpUrl.get("https://graph.qq.com/"), new OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS)
                .writeTimeout(5, TimeUnit.SECONDS).callTimeout(12, TimeUnit.SECONDS).build());
    }

    QqHttpIdentityProvider(ObjectMapper json, HttpUrl endpoint, OkHttpClient http) {
        this.json = json.rebuild().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
        this.endpoint = endpoint;
        this.http = http.newBuilder().followRedirects(false).followSslRedirects(false).build();
    }

    @Override
    public String exchangeCode(QqOAuthSettings settings, String code) {
        HttpUrl tokenUrl = endpoint.newBuilder().addPathSegments("oauth2.0/token")
                .addQueryParameter("grant_type", "authorization_code")
                .addQueryParameter("client_id", settings.appId())
                .addQueryParameter("client_secret", settings.appKey())
                .addQueryParameter("code", code)
                .addQueryParameter("redirect_uri", settings.redirectUri()).build();
        String token = tokenFrom(get(tokenUrl));
        String body = get(endpoint.newBuilder().addPathSegments("oauth2.0/me")
                .addQueryParameter("access_token", token).addQueryParameter("fmt", "json").build());
        try {
            var identity = json.readTree(body);
            String openId = identity.path("openid").asText();
            if (!settings.appId().equals(identity.path("client_id").asText())
                    || !identity.path("openid").isTextual() || !openId.matches("[A-Za-z0-9_-]{1,256}")
                    || identity.has("error")) throw authError();
            return openId;
        } catch (Exception failure) {
            throw authError();
        }
    }

    private String get(HttpUrl url) {
        try (Response response = http.newCall(new Request.Builder().url(url).get().build()).execute()) {
            var body = response.body();
            if (!response.isSuccessful() || body == null || body.contentLength() > MAX_RESPONSE_BYTES) throw authError();
            var source = body.source();
            if (source.request(MAX_RESPONSE_BYTES + 1L)) throw authError();
            return source.readUtf8();
        } catch (Exception failure) {
            // Do not attach the URL, provider response or exception: those can contain credentials.
            throw authError();
        }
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
