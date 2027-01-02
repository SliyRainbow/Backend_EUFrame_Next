package com.eypasoft.euframe.user.identity.adapter.out.oauth;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider.QqOAuthSettings;
import tools.jackson.databind.json.JsonMapper;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.SocketPolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class QqHttpIdentityProviderTest {
    private static final QqOAuthSettings SETTINGS = new QqOAuthSettings(true, "fixture-client", "fixture-secret",
            "https://next.example.test/oauth/qq/callback");
    private MockWebServer server;
    private QqHttpIdentityProvider provider;

    @BeforeEach
    void setUp() throws Exception {
        server = new MockWebServer();
        server.start();
        provider = new QqHttpIdentityProvider(JsonMapper.builder().build(), server.url("/").uri(),
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).followRedirects(HttpClient.Redirect.NEVER).build(),
                Duration.ofSeconds(2));
    }

    @AfterEach
    void close() throws Exception {
        server.close();
    }

    @Test
    void exchangesEncodedCodeAndChecksTheIdentityBelongsToOurApplication() throws Exception {
        server.enqueue(new MockResponse().setBody("access_token=fixture%2Btoken&expires_in=7776000"));
        server.enqueue(new MockResponse().setBody("{\"client_id\":\"fixture-client\",\"openid\":\"ABC123\"}"));

        assertThat(provider.exchangeCode(SETTINGS, "code+&=?")).isEqualTo("ABC123");
        var token = server.takeRequest(1, TimeUnit.SECONDS);
        assertThat(token).isNotNull();
        assertThat(token.getRequestUrl().encodedPath()).isEqualTo("/oauth2.0/token");
        assertThat(token.getRequestUrl().queryParameter("code")).isEqualTo("code+&=?");
        assertThat(token.getRequestUrl().queryParameter("redirect_uri")).isEqualTo(SETTINGS.redirectUri());
        var identity = server.takeRequest(1, TimeUnit.SECONDS);
        assertThat(identity).isNotNull();
        assertThat(identity.getRequestUrl().queryParameter("access_token")).isEqualTo("fixture+token");
        assertThat(identity.getRequestUrl().queryParameter("client_secret")).isNull();
        assertThat(identity.getRequestUrl().queryParameter("fmt")).isEqualTo("json");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "callback({\"error\":100021})", "access_token=", "access_token=%XX",
            "access_token=first&access_token=second", "access_token=token&error=1", "access_token=bad%0Atoken"})
    void invalidTokenResponsesNeverReachTheIdentityEndpoint(String response) {
        server.enqueue(new MockResponse().setBody(response));
        expectFailure();
        assertThat(server.getRequestCount()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"invalid", "{}", "{\"client_id\":\"different-app\",\"openid\":\"ABC123\"}",
            "{\"client_id\":\"fixture-client\",\"openid\":true}",
            "{\"client_id\":\"fixture-client\",\"openid\":\"\"}",
            "{\"client_id\":\"fixture-client\",\"openid\":\"ABC123\",\"error\":1}",
            "callback({\"client_id\":\"fixture-client\",\"openid\":\"ABC123\"})",
            "{\"client_id\":\"other\",\"client_id\":\"fixture-client\",\"openid\":\"ABC123\"}"})
    void invalidOrForeignApplicationIdentitiesAreRejected(String response) {
        server.enqueue(new MockResponse().setBody("access_token=fixture-token"));
        server.enqueue(new MockResponse().setBody(response));
        expectFailure();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void responseLimitAppliesToKnownLengthAndStreamingBodies(boolean chunked) {
        String oversized = "access_token=" + "x".repeat(QqHttpIdentityProvider.MAX_RESPONSE_BYTES);
        server.enqueue(chunked ? new MockResponse().setChunkedBody(oversized, 1024) : new MockResponse().setBody(oversized));
        expectFailure();
        assertThat(server.getRequestCount()).isEqualTo(1);
    }

    @Test
    void identityResponseHasTheSameBoundedRead() {
        server.enqueue(new MockResponse().setBody("access_token=fixture-token"));
        server.enqueue(new MockResponse().setChunkedBody(" ".repeat(QqHttpIdentityProvider.MAX_RESPONSE_BYTES + 1), 1024));
        expectFailure();
    }

    @ParameterizedTest
    @ValueSource(ints = {302, 500})
    void redirectsAndProviderErrorsDoNotLeakCredentialsOrFollowAnotherUrl(int status) {
        server.enqueue(new MockResponse().setResponseCode(status).setHeader("Location", server.url("/unexpected"))
                .setBody("fixture-secret fixture-token"));
        expectFailure();
        assertThat(server.getRequestCount()).isEqualTo(1);
    }

    @Test
    void unresponsiveProviderIsBoundedByCallTimeout() {
        provider = new QqHttpIdentityProvider(JsonMapper.builder().build(), server.url("/").uri(),
                HttpClient.newBuilder().connectTimeout(Duration.ofMillis(150)).followRedirects(HttpClient.Redirect.NEVER).build(),
                Duration.ofMillis(150));
        server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));
        expectFailure();
    }

    private void expectFailure() {
        assertThatThrownBy(() -> provider.exchangeCode(SETTINGS, "fixture-code"))
                .isInstanceOf(BusinessException.class).hasMessage("QQ 登录验证失败，请重试").hasNoCause();
    }
}
