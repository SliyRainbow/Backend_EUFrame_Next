package com.eypasoft.euframe.config;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

class CookieCsrfFilterTest {

    private final CookieCsrfFilter filter = new CookieCsrfFilter();

    @Test
    void rejectsUnsafeApiRequestWithoutProofHeader() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("PUT", "/api/interaction/articles/1/reactions/like");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(chain.getRequest()).isNull();
    }

    @Test
    void acceptsUnsafeApiRequestWithProofHeader() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("PUT", "/api/interaction/articles/1/reactions/like");
        request.addHeader(CookieCsrfFilter.HEADER_NAME, "1");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).isSameAs(request);
    }

    @Test
    void safeReadsRemainCompatible() throws Exception {
        MockHttpServletRequest get = new MockHttpServletRequest("GET", "/api/content/articles/1");
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(get, new MockHttpServletResponse(), chain);

        assertThat(chain.getRequest()).isSameAs(get);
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
        return new MockHttpServletRequest("DELETE", "/api/themes/1");
    }
}
