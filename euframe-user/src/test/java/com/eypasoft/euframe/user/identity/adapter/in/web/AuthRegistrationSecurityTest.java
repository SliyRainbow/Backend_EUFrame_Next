package com.eypasoft.euframe.user.identity.adapter.in.web;

import com.eypasoft.euframe.user.identity.application.query.AccountSummary;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.utils.RateLimiter;
import com.eypasoft.euframe.common.utils.JwtUtil;
import com.eypasoft.euframe.common.utils.TokenBlacklistService;
import com.eypasoft.euframe.common.security.ClientIpResolver;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.LoginResponse;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.RegisterRequest;
import com.eypasoft.euframe.user.identity.application.AuthService;
import com.eypasoft.euframe.user.identity.application.QqOAuthService;
import com.eypasoft.euframe.user.identity.application.RefreshSessionService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AuthRegistrationSecurityTest {

    @Test
    void registrationReturnsOnlyPublicLoginSummary() throws Exception {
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

        AccountSummary user = new AccountSummary(
                7L, "new_user", "New User", "/uploads/avatar.png"
        );
        when(authService.register(any(com.eypasoft.euframe.user.identity.application.command.RegisterAccountCommand.class))).thenReturn(user);
        when(rateLimiter.tryAcquire(any(String.class), anyInt(), anyLong())).thenReturn(true);
        when(clientIpResolver.resolve(any())).thenReturn("127.0.0.1");

        RegisterRequest body = new RegisterRequest();
        body.setUsername("new_user");
        body.setEmail("private@example.com");
        body.setPassword("password1");

        var created = controller.register(body, new MockHttpServletRequest());
        assertEquals(201, created.getStatusCode().value());
        assertEquals("/api/v1/users/7", created.getHeaders().getLocation().toString());
        ApiData<LoginResponse> result = created.getBody();
        String json = new ObjectMapper().writeValueAsString(result);

        assertEquals(7L, result.data().getId());
        assertTrue(json.contains("new_user"));
        assertFalse(json.contains("bcrypt-hash"));
        assertFalse(json.contains("private@example.com"));
        assertFalse(json.contains("13800000000"));
        assertFalse(json.contains("\"role\""));
    }
}
