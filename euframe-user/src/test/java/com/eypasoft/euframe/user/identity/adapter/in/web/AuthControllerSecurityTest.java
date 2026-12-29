package com.eypasoft.euframe.user.identity.adapter.in.web;

import com.eypasoft.euframe.common.exception.FailureReason;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedSession;
import com.eypasoft.euframe.security.RateLimiter;
import com.eypasoft.euframe.security.JwtUtil;
import com.eypasoft.euframe.security.TokenBlacklistService;
import com.eypasoft.euframe.security.ClientIpResolver;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.ActiveSessionResponse;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.LoginRequest;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.LoginResponse;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.QqBindRequest;
import com.eypasoft.euframe.user.identity.application.AuthService;
import com.eypasoft.euframe.user.identity.application.LoginResult;
import com.eypasoft.euframe.user.identity.application.QqOAuthService;
import com.eypasoft.euframe.user.identity.application.RefreshSessionService;
import com.eypasoft.euframe.user.identity.application.port.in.RefreshSessionUseCase;
import com.eypasoft.euframe.user.identity.domain.SessionChannel;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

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

    @ParameterizedTest
    @ValueSource(strings = {" ReviewUser", "reviewuser ", "\tReviewUser\t"})
    void accountPaddingCannotBypassThePasswordLoginThrottle(String account) {
        var auth = mock(AuthService.class);
        var limiter = mock(RateLimiter.class);
        var controller = new AuthController(auth, mock(JwtUtil.class), mock(TokenBlacklistService.class), limiter,
                mock(QqOAuthService.class), mock(ClientIpResolver.class), mock(RefreshSessionService.class), false);
        when(limiter.tryAcquire(anyString(), anyInt(), anyLong())).thenReturn(true);
        when(limiter.tryAcquire("auth:login:acc:reviewuser", 5, 60)).thenReturn(false);
        when(auth.login(any())).thenThrow(new BusinessException(401, "credential-probe"));
        var request = new LoginRequest();
        request.setAccount(account);
        request.setPassword("Password1234");

        var failure = assertThrows(BusinessException.class,
                () -> controller.login(request, new MockHttpServletRequest(), new MockHttpServletResponse()));

        assertEquals(429, failure.getStatus());
        verify(auth, never()).login(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {" ReviewUser", "reviewuser ", "\tReviewUser\t"})
    void accountPaddingCannotBypassTheQqBindingThrottle(String account) {
        var oauth = mock(QqOAuthService.class);
        var limiter = mock(RateLimiter.class);
        var controller = new AuthController(mock(AuthService.class), mock(JwtUtil.class), mock(TokenBlacklistService.class), limiter,
                oauth, mock(ClientIpResolver.class), mock(RefreshSessionService.class), false);
        when(limiter.tryAcquire(anyString(), anyInt(), anyLong())).thenReturn(true);
        when(limiter.tryAcquire("auth:qq:bind:acc:reviewuser", 5, 300)).thenReturn(false);
        when(oauth.bind(anyString(), anyString(), anyString(), anyString())).thenThrow(new BusinessException(401, "credential-probe"));
        var request = new QqBindRequest();
        request.setTicket("ticket");
        request.setAccount(account);
        request.setPassword("Password1234");
        var http = new MockHttpServletRequest();
        http.setCookies(new Cookie("euframe_qq_state", "state"));

        var failure = assertThrows(BusinessException.class, () -> controller.qqBind(request, http, new MockHttpServletResponse()));

        assertEquals(429, failure.getStatus());
        verify(oauth, never()).bind(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void oauthCallbackRequiresTheBrowserThatStartedTheLogin() {
        var oauth = mock(QqOAuthService.class);
        var controller = new AuthController(mock(AuthService.class), mock(JwtUtil.class),
                mock(TokenBlacklistService.class), mock(RateLimiter.class), oauth,
                mock(ClientIpResolver.class), mock(RefreshSessionService.class), false);
        when(oauth.authorizationUrl("/")).thenReturn("https://graph.qq.com/oauth2.0/authorize?state=browser-state");
        var start = new MockHttpServletResponse();
        controller.qqStart("/", start);
        assertTrue(start.getHeaders(HttpHeaders.SET_COOKIE).stream().anyMatch(cookie ->
                cookie.contains("euframe_qq_state=browser-state") && cookie.contains("HttpOnly")));
        var request = new MockHttpServletRequest();
        assertThrows(BusinessException.class, () -> controller.qqCallback("code", "browser-state", request, new MockHttpServletResponse()));
        request.setCookies(new Cookie("euframe_qq_state", "another-browser"));
        assertThrows(BusinessException.class, () -> controller.qqCallback("code", "browser-state", request, new MockHttpServletResponse()));
        verify(oauth, never()).callback(anyString(), anyString());
        request.setCookies(new Cookie("euframe_qq_state", "browser-state"));
        when(oauth.callback("code", "browser-state")).thenReturn(new QqOAuthService.CallbackResult("/", "binding-ticket", null));
        var handoff = new MockHttpServletResponse();
        assertEquals(302, controller.qqCallback("code", "browser-state", request, handoff).getStatusCode().value());
        assertTrue(handoff.getHeaders(HttpHeaders.SET_COOKIE).stream().anyMatch(cookie ->
                cookie.contains("euframe_qq_state=browser-state") && cookie.contains("Max-Age=600") && cookie.contains("HttpOnly")));
    }

    private static RefreshSessionService.IssuedSession refresh(long sessionId) {
        return new RefreshSessionService.IssuedSession(sessionId, "selector-value", "verifier-value",
                Instant.now().plusSeconds(1800));
    }

    @Test
    void oauthRedirectHandsOffWithoutMutatingSessionCookies() {
        var oauth = mock(QqOAuthService.class);
        var controller = new AuthController(mock(AuthService.class), mock(JwtUtil.class), mock(TokenBlacklistService.class),
                mock(RateLimiter.class), oauth, mock(ClientIpResolver.class), mock(RefreshSessionService.class), false);
        var request = new MockHttpServletRequest();
        request.setCookies(new Cookie("euframe_qq_state", "state"));
        when(oauth.callback("code", "state")).thenReturn(new QqOAuthService.CallbackResult("/account", null, "a".repeat(64)));
        var response = new MockHttpServletResponse();
        var result = controller.qqCallback("code", "state", request, response);
        assertTrue(result.getHeaders().getLocation().getPath().equals("/auth/qq/complete"));
        var cookies = response.getHeaders(HttpHeaders.SET_COOKIE);
        assertEquals(2, cookies.size());
        assertTrue(cookies.stream().allMatch(cookie -> cookie.startsWith("euframe_qq_state=") && cookie.contains("HttpOnly")));
        assertTrue(cookies.stream().anyMatch(cookie -> cookie.contains("Path=/oauth/qq/callback") && cookie.contains("Max-Age=0")));
        assertTrue(cookies.stream().anyMatch(cookie -> cookie.contains("Path=/api/v1/auth/qq;") && cookie.contains("Max-Age=300")));
        assertEquals("no-referrer", response.getHeader("Referrer-Policy"));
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
        when(authService.login(any(com.eypasoft.euframe.user.identity.application.command.PasswordLoginCommand.class)))
                .thenReturn(new LoginResult("long-lived-jwt", new com.eypasoft.euframe.user.identity.application.query.AccountSummary(
                        browserResponse.getId(), browserResponse.getUsername(), browserResponse.getNickname(), browserResponse.getAvatar()), refresh(9L)));
        when(rateLimiter.tryAcquire(any(String.class), anyInt(), anyLong()))
                .thenReturn(true);
        when(clientIpResolver.resolve(any(HttpServletRequest.class))).thenReturn("127.0.0.1");

        LoginRequest requestBody = new LoginRequest();
        requestBody.setAccount("demo");
        requestBody.setPassword("password1");
        HttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        ApiData<LoginResponse> result = controller.login(requestBody, request, response);

        assertNotNull(result.data());
        assertEquals(42L, result.data().getId());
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
        assertTrue(refreshCookie.contains("Path=/api/v1/auth"),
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

        assertEquals(FailureReason.REFRESH_REJECTED, error.getReason());
        verify(refreshSessions, never()).rotate(anyString());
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
        when(jwtUtil.generateToken(42L, 3L, 11L)).thenReturn("fresh-access-jwt");
        when(refreshSessions.rotate("sel-old.ver-old")).thenReturn(
                new RefreshSessionService.RotatedSession(42L, 3L, refresh(11L)));

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie(AuthController.REFRESH_COOKIE_NAME, "sel-old.ver-old"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        ApiData<Map<String, Object>> result = controller.refresh(request, response);

        assertNotNull(result.data());
        assertEquals(Boolean.TRUE, result.data().get("refreshed"));
        List<String> setCookies = response.getHeaders(HttpHeaders.SET_COOKIE);
        assertTrue(setCookies.stream().anyMatch(c ->
                c.startsWith(AuthController.AUTH_COOKIE_NAME + "=fresh-access-jwt")));
        assertTrue(setCookies.stream().anyMatch(c ->
                c.startsWith(AuthController.REFRESH_COOKIE_NAME + "=selector-value.verifier-value")));
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void sessionEndpointsRequireAuthenticationAndDelegateToRefreshSessionUseCase() throws Exception {
        RefreshSessionUseCase refreshSessions = mock(RefreshSessionUseCase.class);
        AuthController controller = new AuthController(
                mock(AuthService.class),
                mock(JwtUtil.class),
                mock(TokenBlacklistService.class),
                mock(RateLimiter.class),
                mock(QqOAuthService.class),
                mock(ClientIpResolver.class),
                refreshSessions,
                false
        );

        assertEquals(401, assertThrows(BusinessException.class, controller::listSessions).getStatus());
        assertEquals(401, assertThrows(BusinessException.class, () -> controller.revokeSession(10L)).getStatus());
        assertEquals(401, assertThrows(BusinessException.class, controller::revokeOtherSessions).getStatus());

        var principal = new AuthenticatedSession(
                new IdentityAccountView(42L, "demo", "Demo", null, null, "USER", 1, 2L, null),
                100L,
                false
        );
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of())
        );

        Instant issued = Instant.parse("2026-12-29T01:00:00Z");
        Instant expires = Instant.parse("2027-01-28T01:00:00Z");
        when(refreshSessions.listActiveSessions(42L, 100L)).thenReturn(List.of(
                new RefreshSessionUseCase.ActiveSession(100L, 90L, SessionChannel.WEB, issued, expires, true),
                new RefreshSessionUseCase.ActiveSession(200L, 91L, SessionChannel.NATIVE, issued, expires, false)
        ));

        ApiData<List<ActiveSessionResponse>> response = controller.listSessions();
        assertEquals(2, response.data().size());
        assertTrue(response.data().get(0).current());
        assertFalse(response.data().get(1).current());

        String json = new ObjectMapper().findAndRegisterModules().writeValueAsString(response);
        assertTrue(json.contains("\"id\":\"100\""));
        assertTrue(json.contains("\"familyId\":\"90\""));
        assertTrue(json.contains("\"clientChannel\":\"NATIVE\""));

        controller.revokeSession(200L);
        verify(refreshSessions).revokeUserSession(42L, 200L);

        controller.revokeOtherSessions();
        verify(refreshSessions).revokeOtherSessions(42L, 100L);
    }
}
