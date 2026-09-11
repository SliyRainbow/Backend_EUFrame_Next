package com.eypasoft.euframe.config;

import com.eypasoft.euframe.common.utils.JwtUtil;
import com.eypasoft.euframe.common.utils.TokenBlacklistService;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JwtAuthenticationFilterTest {

    private JwtUtil jwtUtil;
    private IdentityAccountDirectory users;
    private TokenBlacklistService blacklist;
    private JwtAuthenticationFilter filter;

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
        filter = new JwtAuthenticationFilter(jwtUtil, users, blacklist);
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void authenticatesByUserIdOnlyWhenStatusAndTokenVersionMatch() throws Exception {
        IdentityAccountView user = account(3L);
        when(users.findById(42L)).thenReturn(java.util.Optional.of(user));

        run(jwtUtil.generateToken(42L, 3L));

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();
        assertThat(SecurityContextHolder.getContext().getAuthentication().getPrincipal()).isSameAs(user);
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

        run(jwtUtil.generateToken(42L, 3L));

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    private void run(String token) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer " + token);
        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());
    }

    private IdentityAccountView account(long tokenVersion) {
        return new IdentityAccountView(42L, "user42", "User 42", "", "", "USER", 1,
                tokenVersion, 1);
    }
}
