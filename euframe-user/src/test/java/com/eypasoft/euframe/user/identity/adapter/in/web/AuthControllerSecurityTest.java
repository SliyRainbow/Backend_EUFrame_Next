package com.eypasoft.euframe.user.identity.adapter.in.web;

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
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AuthControllerSecurityTest {

    @Test
    void browserLoginKeepsLongLivedTokenOutOfBodyAndSetsHttpOnlyCookie() throws Exception {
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
                false
        );

        LoginResponse browserResponse = new LoginResponse();
        browserResponse.setId(42L);
        browserResponse.setUsername("demo");
        browserResponse.setNickname("Demo");
        when(authService.login(any(LoginRequest.class)))
                .thenReturn(new LoginResult("long-lived-jwt", browserResponse));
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

        String setCookie = response.getHeader(HttpHeaders.SET_COOKIE);
        assertNotNull(setCookie);
        assertTrue(setCookie.contains(AuthController.AUTH_COOKIE_NAME + "=long-lived-jwt"));
        assertTrue(setCookie.toLowerCase().contains("httponly"));
    }

}
