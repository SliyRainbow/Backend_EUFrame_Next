package com.eypasoft.euframe.config;

import com.eypasoft.euframe.security.JwtUtil;
import com.eypasoft.euframe.security.TokenBlacklistService;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import com.eypasoft.euframe.user.api.AccessSessionVerifier;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessResourceFailureException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.Cookie;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class JwtAuthenticationFilterTest {

    private JwtUtil jwtUtil;
    private IdentityAccountDirectory users;
    private TokenBlacklistService blacklist;
    private JwtAuthenticationFilter filter;
    private AccessSessionVerifier sessions;

    @BeforeEach
    void setUp() {
        jwtUtil = new JwtUtil();
        ReflectionTestUtils.setField(jwtUtil, "secretKey", "0123456789abcdef0123456789abcdef");
        ReflectionTestUtils.setField(jwtUtil, "expirationTime", 60_000L);
        ReflectionTestUtils.setField(jwtUtil, "issuer", "euframe");
        ReflectionTestUtils.setField(jwtUtil, "audience", "euframe-web");
        jwtUtil.init();
        users = mock(IdentityAccountDirectory.class);
        blacklist = mock(TokenBlacklistService.class);
        sessions = mock(AccessSessionVerifier.class);
        when(sessions.authenticate(42L, 10L, 3L)).thenAnswer(call -> users.findById(42L)
                .filter(account -> account.active() && account.currentTokenVersion() == 3L)
                .map(account -> new com.eypasoft.euframe.common.security.AuthenticatedSession(account, 10L)));
        filter = new JwtAuthenticationFilter(jwtUtil, blacklist, sessions);
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void authenticatesByUserIdOnlyWhenStatusAndTokenVersionMatch() throws Exception {
        IdentityAccountView user = account(3L);
        when(users.findById(42L)).thenReturn(java.util.Optional.of(user));

        run(jwtUtil.generateToken(42L, 3L, 10L));

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();
        var principal = (AuthenticatedAccount) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        assertThat(principal.getId()).isEqualTo(user.id());
        assertThat(principal.getSessionId()).isEqualTo(10L);
        verify(blacklist).isTokenRevoked(anyString(), eq(42L), anyLong());
        verifyNoMoreInteractions(blacklist);
    }

    @Test
    void rejectsWebSocketTicketOnRestApi() throws Exception {
        run(jwtUtil.generateShortLivedTicket(42L, 3L));

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verify(users, never()).findById(42L);
    }

    @Test
    void rejectsStaleTokenVersionEvenWhenSignatureIsValid() throws Exception {
        IdentityAccountView user = account(4L);
        when(users.findById(42L)).thenReturn(java.util.Optional.of(user));

        run(jwtUtil.generateToken(42L, 3L, 10L));

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void expiredTokenStaysAnonymousButMarksTheRequestForTheEntryPoint() throws Exception {
        String expired = expiredToken();

        MockHttpServletRequest request = request(expired);
        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

        // 过期 ≠ 无效：请求按游客放行（公开 URL 不受影响），但留下 auth.access_expired 信号。
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(request.getAttribute(JwtAuthenticationFilter.EXPIRED_TOKEN_ATTRIBUTE))
                .isEqualTo(Boolean.TRUE);
    }

    @Test
    void tamperedTokenSetsNoExpiredMarker() throws Exception {
        String tampered = jwtUtil.generateToken(42L, 3L, 10L) + "x";

        MockHttpServletRequest request = request(tampered);
        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(request.getAttribute(JwtAuthenticationFilter.EXPIRED_TOKEN_ATTRIBUTE)).isNull();
    }

    /** 用真实签名密钥生成"签名有效但已过期"的令牌：exp 在签发前。 */
    private String expiredToken() {
        ReflectionTestUtils.setField(jwtUtil, "expirationTime", -60_000L);
        String token = jwtUtil.generateToken(42L, 3L, 10L);
        ReflectionTestUtils.setField(jwtUtil, "expirationTime", 60_000L);
        return token;
    }

    private void run(String token) throws Exception {
        filter.doFilter(request(token), new MockHttpServletResponse(), new MockFilterChain());
    }

    @Test
    void redisFailureReturnsServiceUnavailableWithoutExecutingTheRequest() throws Exception {
        when(blacklist.isTokenRevoked(anyString(), eq(42L), anyLong()))
                .thenThrow(new DataAccessResourceFailureException("private connection detail"));
        var request = request(jwtUtil.generateToken(42L, 3L, 10L));
        var response = new MockHttpServletResponse();
        var chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(response.getContentAsString()).contains("\"status\":503").doesNotContain("private connection detail");
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(response.getHeader("Retry-After")).isEqualTo("5");
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        org.mockito.Mockito.verifyNoInteractions(chain, users);
    }

    @Test
    void identityLookupFailureIsNotReportedAsAnInvalidToken() throws Exception {
        when(users.findById(42L)).thenThrow(new DataAccessResourceFailureException("database unavailable"));
        var response = new MockHttpServletResponse();
        var chain = mock(FilterChain.class);

        filter.doFilter(request(jwtUtil.generateToken(42L, 3L, 10L)), response, chain);

        assertThat(response.getStatus()).isEqualTo(503);
        org.mockito.Mockito.verifyNoInteractions(chain);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void malformedTokenRemainsUnauthenticatedWithoutQueryingInfrastructure() throws Exception {
        var chain = new MockFilterChain();
        var request = request("not-a-jwt");
        var response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).isSameAs(request);
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        org.mockito.Mockito.verifyNoInteractions(blacklist, users);
    }

    @ParameterizedTest
    @ValueSource(strings = {"websocket", "revoked", "user-revoked", "valid"})
    void downstreamFailurePropagatesOnce(String scenario) throws Exception {
        String token = scenario.equals("websocket")
                ? jwtUtil.generateShortLivedTicket(42L, 3L) : jwtUtil.generateToken(42L, 3L, 10L);
        when(blacklist.isTokenRevoked(anyString(), eq(42L), anyLong()))
                .thenReturn(scenario.equals("revoked") || scenario.equals("user-revoked"));
        when(users.findById(42L)).thenReturn(java.util.Optional.of(account(3L)));
        var calls = new AtomicInteger();
        var failure = new IOException("downstream");
        FilterChain chain = (request, response) -> {
            calls.incrementAndGet();
            throw failure;
        };

        assertThatThrownBy(() -> filter.doFilter(request(token), new MockHttpServletResponse(), chain))
                .isSameAs(failure);
        assertThat(calls.get()).isEqualTo(1);
    }

    private MockHttpServletRequest request(String token) {
        var request = new MockHttpServletRequest();
        request.setCookies(new Cookie(JwtAuthenticationFilter.AUTH_COOKIE_NAME, token));
        return request;
    }

    @Test
    void sessionCredentialsAreAcceptedOnlyFromTheirIssuingChannel() throws Exception {
        var bearer = new MockHttpServletRequest();
        bearer.addHeader("Authorization", "Bearer " + jwtUtil.generateToken(42L, 3L, 10L));
        filter.doFilter(bearer, new MockHttpServletResponse(), new MockFilterChain());
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        filter.doFilter(request(jwtUtil.generateNativeToken(42L, 3L, 10L)), new MockHttpServletResponse(), new MockFilterChain());
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        org.mockito.Mockito.verifyNoInteractions(sessions, blacklist);
    }

    private IdentityAccountView account(long tokenVersion) {
        return new IdentityAccountView(42L, "user42", "User 42", "", "", "USER", 1,
                tokenVersion, 1);
    }

    @Test
    void revokedSessionRejectsEveryAccessTokenItIssued() throws Exception {
        when(users.findById(42L)).thenReturn(java.util.Optional.of(account(3L)));
        when(sessions.authenticate(42L, 10L, 3L)).thenReturn(java.util.Optional.empty());
        run(jwtUtil.generateToken(42L, 3L, 10L));
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void legacyAccessRequiresRefreshInsteadOfBypassingSessionRevocation() throws Exception {
        var request = request(jwtUtil.generateToken(42L, 3L));
        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(request.getAttribute(JwtAuthenticationFilter.EXPIRED_TOKEN_ATTRIBUTE)).isEqualTo(true);
    }

    @Test
    void sessionStoreFailureIsUnavailableRatherThanAnonymous() throws Exception {
        when(sessions.authenticate(42L, 10L, 3L)).thenThrow(new DataAccessResourceFailureException("private detail"));
        var response = new MockHttpServletResponse();
        var chain = mock(FilterChain.class);
        filter.doFilter(request(jwtUtil.generateToken(42L, 3L, 10L)), response, chain);
        assertThat(response.getStatus()).isEqualTo(503);
        org.mockito.Mockito.verifyNoInteractions(chain);
    }
}
