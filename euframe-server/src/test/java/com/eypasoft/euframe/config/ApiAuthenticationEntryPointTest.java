package com.eypasoft.euframe.config;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.InsufficientAuthenticationException;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 没登录的请求一律 HTTP 401 + 标准信封：令牌过期、或浏览器还留着会话提示的回 auth.access_expired 让客户端刷新，其余回 401「请先登录」。
 * 不能回 403——前端把 403 当成「无权操作」，游客会看到「权限不足」。
 */
class ApiAuthenticationEntryPointTest {

    private final ApiAuthenticationEntryPoint entryPoint = new ApiAuthenticationEntryPoint();
    private final ObjectMapper json = JsonMapper.builder().build();

    @AfterEach
    void resetLocale() {
        LocaleContextHolder.resetLocaleContext();
    }

    @Test
    void aVisitorWithoutAnySessionIsAskedToSignIn() throws Exception {
        LocaleContextHolder.setLocale(Locale.SIMPLIFIED_CHINESE);

        var response = commence(new MockHttpServletRequest());

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentType()).startsWith("application/problem+json");
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        JsonNode body = body(response);
        assertThat(body.get("status").asInt()).isEqualTo(401);
        assertThat(body.get("code").asText()).isEqualTo("api.authentication_required");
        assertThat(body.get("detail").asText()).isEqualTo("请先登录");
        assertThat(body.has("data")).isFalse();
    }

    @Test
    void anExpiredAccessTokenAsksTheClientToRefresh() throws Exception {
        var request = new MockHttpServletRequest();
        request.setAttribute(JwtAuthenticationFilter.EXPIRED_TOKEN_ATTRIBUTE, Boolean.TRUE);

        var response = commence(request);

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(body(response).get("code").asText()).isEqualTo("auth.access_expired");
    }

    /** 访问令牌的 cookie 先到期被浏览器丢了，刷新令牌还在：照样让客户端去刷新，但不给任何身份 */
    @Test
    void aSessionHintLeftInTheBrowserAlsoAsksForARefresh() throws Exception {
        var request = new MockHttpServletRequest();
        request.setCookies(new Cookie(ApiAuthenticationEntryPoint.SESSION_HINT_COOKIE_NAME, "1"));

        var response = commence(request);

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(body(response).get("code").asText()).isEqualTo("auth.access_expired");
    }

    @Test
    void otherLanguagesReceiveTheTranslatedMessage() throws Exception {
        LocaleContextHolder.setLocale(Locale.ENGLISH);

        var response = commence(new MockHttpServletRequest());

        assertThat(body(response).get("detail").asText()).isEqualTo("Please sign in");
        assertThat(response.getHeaders("Vary")).contains("Accept-Language");
    }

    private MockHttpServletResponse commence(MockHttpServletRequest request) throws Exception {
        var response = new MockHttpServletResponse();
        entryPoint.commence(request, response, new InsufficientAuthenticationException("Full authentication is required"));
        return response;
    }

    private JsonNode body(MockHttpServletResponse response) throws Exception {
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8));
    }
}
