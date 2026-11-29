package com.eypasoft.euframe.config;

import com.eypasoft.euframe.common.security.WebSocketOrigins;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

class CookieCsrfFilterTest {

    private final CookieCsrfFilter filter = new CookieCsrfFilter(new WebSocketOrigins("https://next.eqmemory.cn"));

    @ParameterizedTest
    @ValueSource(strings = {"xhr", "xhr_streaming", "xhr_send"})
    void permitsSockJsTransportFromTheConfiguredBrowserOrigin(String transport) throws Exception {
        var request = new MockHttpServletRequest("POST", "/api/ws/485/session/" + transport);
        request.setCookies(new Cookie(JwtAuthenticationFilter.AUTH_COOKIE_NAME, "session"));
        request.addHeader("Origin", "https://next.eqmemory.cn");
        var chain = new MockFilterChain();
        filter.doFilter(request, new MockHttpServletResponse(), chain);
        assertThat(chain.getRequest()).isSameAs(request);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "null", "https://unlisted.example"})
    void transportWithoutATrustedOriginStillRequiresCsrfProof(String origin) throws Exception {
        var request = new MockHttpServletRequest("POST", "/api/ws/485/session/xhr_send");
        if (!origin.isEmpty()) request.addHeader("Origin", origin);
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        assertThat(response.getStatus()).isEqualTo(403);
    }

    @Test
    void trustedOriginDoesNotExemptBusinessWrites() throws Exception {
        var request = new MockHttpServletRequest("POST", "/api/v1/commerce/payments/recharges");
        request.addHeader("Origin", "https://next.eqmemory.cn");
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        assertThat(response.getStatus()).isEqualTo(403);
    }

    @Test
    void rejectsUnsafeApiRequestWithoutProofHeader() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("PUT", "/api/v1/interaction/articles/1/reactions/like");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(chain.getRequest()).isNull();
        // 与控制器错误同一个信封，带 messageKey
        assertThat(response.getContentAsString(java.nio.charset.StandardCharsets.UTF_8))
                .contains("\"status\":403").contains("\"code\":\"api.forbidden\"");
    }

    @Test
    void acceptsUnsafeApiRequestWithProofHeader() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("PUT", "/api/v1/interaction/articles/1/reactions/like");
        request.addHeader(CookieCsrfFilter.HEADER_NAME, "1");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).isSameAs(request);
    }

    @Test
    void safeReadsRemainCompatible() throws Exception {
        MockHttpServletRequest get = new MockHttpServletRequest("GET", "/api/v1/content/articles/1");
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(get, new MockHttpServletResponse(), chain);

        assertThat(chain.getRequest()).isSameAs(get);
    }

    @Test
    void signedPaymentNotificationReachesSignatureVerificationWithoutBrowserProof() throws Exception {
        var request = new MockHttpServletRequest("POST", "/api/commerce/payments/epay/notify");
        request.setContentType("application/x-www-form-urlencoded");
        var chain = new MockFilterChain();

        filter.doFilter(request, new MockHttpServletResponse(), chain);

        assertThat(chain.getRequest()).isSameAs(request);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/commerce/payments/epay/notify/extra", "/api/v1/commerce/payments/recharges",
            "/api/v1/auth/login", "/api/v1/auth/register", "/api/v1/auth/refresh", "/api/v1/auth/logout"})
    void paymentExceptionDoesNotExemptOtherBrowserWrites(String path) throws Exception {
        var request = new MockHttpServletRequest("POST", path);
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(chain.getRequest()).isNull();
    }

    @Test
    void servletContextPathCannotBypassBrowserWriteProtection() throws Exception {
        var request = new MockHttpServletRequest("POST", "/community/api/auth/login");
        request.setContextPath("/community");
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(chain.getRequest()).isNull();
    }

    @Test
    void paymentNotificationExceptionWorksInsideServletContext() throws Exception {
        var request = new MockHttpServletRequest("POST", "/community/api/commerce/payments/epay/notify");
        request.setContextPath("/community");
        var chain = new MockFilterChain();

        filter.doFilter(request, new MockHttpServletResponse(), chain);

        assertThat(chain.getRequest()).isSameAs(request);
    }

    @Test
    void bearerClientWithoutAuthenticationCookieRemainsCompatible() throws Exception {
        MockHttpServletRequest bearer = unsafeRequest();
        bearer.addHeader("Authorization", "Bearer token");
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(bearer, new MockHttpServletResponse(), chain);

        assertThat(chain.getRequest()).isSameAs(bearer);
    }

    @Test
    void authenticationCookieCannotUseArbitraryBearerHeaderToBypassCsrf() throws Exception {
        MockHttpServletRequest request = unsafeRequest();
        request.setCookies(new Cookie(JwtAuthenticationFilter.AUTH_COOKIE_NAME, "valid-cookie-token"));
        request.addHeader("Authorization", "Bearer arbitrary-value");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(chain.getRequest()).isNull();
    }

    @Test
    void authenticationCookieStillRequiresCsrfWithBearerShapedHeader() throws Exception {
        MockHttpServletRequest request = unsafeRequest();
        request.setCookies(new Cookie(JwtAuthenticationFilter.AUTH_COOKIE_NAME, "valid-cookie-token"));
        request.addHeader("Authorization", "Bearer header.payload.signature");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(chain.getRequest()).isNull();
    }

    @Test
    void authenticationCookieWithProofHeaderIsAccepted() throws Exception {
        MockHttpServletRequest request = unsafeRequest();
        request.setCookies(new Cookie(JwtAuthenticationFilter.AUTH_COOKIE_NAME, "valid-cookie-token"));
        request.addHeader(CookieCsrfFilter.HEADER_NAME, "1");
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, new MockHttpServletResponse(), chain);

        assertThat(chain.getRequest()).isSameAs(request);
    }

    private static MockHttpServletRequest unsafeRequest() {
        return new MockHttpServletRequest("DELETE", "/api/v1/me/theme");
    }

    @Test
    void refreshCookieCannotBypassCsrfWithAnUnrelatedBearerHeader() throws Exception {
        var request = new MockHttpServletRequest("POST", "/api/v1/auth/refresh");
        request.setCookies(new Cookie("euframe_refresh", "selector.verifier"));
        request.addHeader("Authorization", "Bearer irrelevant");
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(chain.getRequest()).isNull();
    }
}
