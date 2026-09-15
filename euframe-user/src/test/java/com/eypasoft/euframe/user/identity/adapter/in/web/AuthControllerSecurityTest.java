package com.eypasoft.euframe.user.identity.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.utils.RateLimiter;
import com.eypasoft.euframe.common.utils.JwtUtil;
import com.eypasoft.euframe.common.utils.TokenBlacklistService;
import com.eypasoft.euframe.common.security.ClientIpResolver;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.LoginRequest;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.LoginResponse;
import com.eypasoft.euframe.user.identity.application.AuthService;
import com.eypasoft.euframe.user.identity.application.LoginResult;
import com.eypasoft.euframe.user.identity.application.QqOAuthService;
import com.eypasoft.euframe.user.identity.application.RefreshSessionService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthControllerSecurityTest {

    private static RefreshSessionService.IssuedSession refresh(long sessionId) {
        return new RefreshSessionService.IssuedSession(sessionId, "selector-value", "verifier-value",
                Instant.now().plusSeconds(1800));
    }

    @Test
    void browserLoginKeepsLongLivedTokenOutOfBodyAndSetsHttpOnlyCookies() throws Exception {
        AuthService authService = mock(AuthService.class);
        RateLimiter rateLimiter = mock(RateLimiter.class);
        ClientIpResolver clientIpResolver = mock(ClientIpResolver.class);
        AuthController controller = new AuthController(
                authService,
                mock(JwtUtil.class),
                mock(TokenBlacklistService.class),
                rateLimiter,
                mock(QqOAuthService.class),
                clientIpResolver,
                mock(RefreshSessionService.class),
                false
        );

        LoginResponse browserResponse = new LoginResponse();
        browserResponse.setId(42L);
        browserResponse.setUsername("demo");
        browserResponse.setNickname("Demo");
        when(authService.login(any(LoginRequest.class)))
                .thenReturn(new LoginResult("long-lived-jwt", browserResponse, refresh(9L)));
        when(rateLimiter.tryAcquire(any(String.class), anyInt(), anyLong()))
                .thenReturn(true);
        when(clientIpResolver.resolve(any(HttpServletRequest.class))).thenReturn("127.0.0.1");

        LoginRequest requestBody = new LoginRequest();
        requestBody.setAccount("demo");
        requestBody.setPassword("password1");
        HttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        Result<LoginResponse> result = controller.login(requestBody, request, response);

        assertEquals(200, result.getCode());
        assertEquals(42L, result.getData().getId());
        String responseJson = new ObjectMapper().writeValueAsString(result);
        assertFalse(responseJson.contains("\"token\""), "browser response body must not contain token");
        assertFalse(responseJson.contains("verifier-value"), "refresh verifier must never be serialized");

        List<String> setCookies = response.getHeaders(HttpHeaders.SET_COOKIE);
        assertEquals(3, setCookies.size(), "login must set access, refresh and hint cookies");
        String accessCookie = setCookies.stream()
                .filter(c -> c.startsWith(AuthController.AUTH_COOKIE_NAME + "=")).findFirst().orElse(null);
        String refreshCookie = setCookies.stream()
                .filter(c -> c.startsWith(AuthController.REFRESH_COOKIE_NAME + "=")).findFirst().orElse(null);
        String hintCookie = setCookies.stream()
                .filter(c -> c.startsWith(AuthController.SESSION_HINT_COOKIE_NAME + "=")).findFirst().orElse(null);
        assertNotNull(accessCookie);
        assertNotNull(refreshCookie);
        assertNotNull(hintCookie);
        assertTrue(accessCookie.contains(AuthController.AUTH_COOKIE_NAME + "=long-lived-jwt"));
        assertTrue(accessCookie.toLowerCase().contains("httponly"));
        assertTrue(refreshCookie.contains(AuthController.REFRESH_COOKIE_NAME + "=selector-value.verifier-value"));
        assertTrue(refreshCookie.toLowerCase().contains("httponly"));
        assertTrue(refreshCookie.contains("Path=/api/auth"),
                "refresh cookie must be scoped to auth endpoints only");
        // 提示 cookie 刻意非 HttpOnly 且 path=/：客户端 boot 恢复要读它。
        assertTrue(hintCookie.contains(AuthController.SESSION_HINT_COOKIE_NAME + "=1"));
        assertTrue(!hintCookie.toLowerCase().contains("httponly"));
    }

    @Test
    void refreshRejectsMissingCookieWithoutTouchingSessionStoreAndClearsHint() {
        RateLimiter rateLimiter = mock(RateLimiter.class);
        ClientIpResolver clientIpResolver = mock(ClientIpResolver.class);
        RefreshSessionService refreshSessions = mock(RefreshSessionService.class);
        AuthController controller = new AuthController(
                mock(AuthService.class),
                mock(JwtUtil.class),
                mock(TokenBlacklistService.class),
                rateLimiter,
                mock(QqOAuthService.class),
                clientIpResolver,
                refreshSessions,
                false
        );
        when(rateLimiter.tryAcquire(any(String.class), anyInt(), anyLong())).thenReturn(true);
        when(clientIpResolver.resolve(any(HttpServletRequest.class))).thenReturn("127.0.0.1");
        MockHttpServletResponse response = new MockHttpServletResponse();

        BusinessException error = assertThrows(BusinessException.class,
                () -> controller.refresh(new MockHttpServletRequest(), response));

        assertEquals(RefreshSessionService.REFRESH_REJECTED_CODE, error.getCode());
        verify(refreshSessions, never()).rotate(anyString(), anyLong());
        // 拒绝时清提示 cookie：客户端 boot 不再反复撞无效刷新。
        assertTrue(response.getHeaders(HttpHeaders.SET_COOKIE).stream()
                .anyMatch(c -> c.startsWith(AuthController.SESSION_HINT_COOKIE_NAME + "=")
                        && c.contains("Max-Age=0")));
    }

    @Test
    void refreshRotatesSessionAndWritesBothCookies() {
        RateLimiter rateLimiter = mock(RateLimiter.class);
        ClientIpResolver clientIpResolver = mock(ClientIpResolver.class);
        AuthService authService = mock(AuthService.class);
        JwtUtil jwtUtil = mock(JwtUtil.class);
        RefreshSessionService refreshSessions = mock(RefreshSessionService.class);
        AuthController controller = new AuthController(
                authService,
                jwtUtil,
                mock(TokenBlacklistService.class),
                rateLimiter,
                mock(QqOAuthService.class),
                clientIpResolver,
                refreshSessions,
                false
        );
        when(rateLimiter.tryAcquire(any(String.class), anyInt(), anyLong())).thenReturn(true);
        when(clientIpResolver.resolve(any(HttpServletRequest.class))).thenReturn("127.0.0.1");
        when(authService.currentTokenVersionForRefresh("sel-old.ver-old")).thenReturn(3L);
        when(jwtUtil.generateToken(42L, 3L)).thenReturn("fresh-access-jwt");
        when(refreshSessions.rotate("sel-old.ver-old", 3L)).thenReturn(
                new RefreshSessionService.RotatedSession(42L, 3L, refresh(11L)));

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie(AuthController.REFRESH_COOKIE_NAME, "sel-old.ver-old"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        Result<Map<String, Object>> result = controller.refresh(request, response);

        assertEquals(200, result.getCode());
        assertEquals(Boolean.TRUE, result.getData().get("refreshed"));
        List<String> setCookies = response.getHeaders(HttpHeaders.SET_COOKIE);
        assertTrue(setCookies.stream().anyMatch(c ->
                c.startsWith(AuthController.AUTH_COOKIE_NAME + "=fresh-access-jwt")));
        assertTrue(setCookies.stream().anyMatch(c ->
                c.startsWith(AuthController.REFRESH_COOKIE_NAME + "=selector-value.verifier-value")));
    }
}
