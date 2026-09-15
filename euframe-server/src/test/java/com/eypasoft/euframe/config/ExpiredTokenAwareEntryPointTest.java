package com.eypasoft.euframe.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.InsufficientAuthenticationException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * B6：未认证入口点的分叉语义——过期令牌 → 401 + 业务码 40101（客户端静默刷新），
 * 其余未认证（无令牌/签名无效）→ 403，与历史默认行为一致。
 */
class ExpiredTokenAwareEntryPointTest {

    private final ExpiredTokenAwareEntryPoint entryPoint = new ExpiredTokenAwareEntryPoint();

    @Test
    void expiredTokenRequestsReceive401WithAccessExpiredCode() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(JwtAuthenticationFilter.EXPIRED_TOKEN_ATTRIBUTE, Boolean.TRUE);
        MockHttpServletResponse response = new MockHttpServletResponse();

        entryPoint.commence(request, response, new InsufficientAuthenticationException("test"));

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentType()).startsWith("application/json");
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(response.getContentAsString(java.nio.charset.StandardCharsets.UTF_8))
                .contains("\"code\":40101")
                .contains("data");
    }

    @Test
    void anonymousRequestsKeepTheHistorical403() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        entryPoint.commence(request, response, new InsufficientAuthenticationException("test"));

        // sendError(403)：与 Spring 默认 Http403ForbiddenEntryPoint 行为一致。
        assertThat(response.getStatus()).isEqualTo(403);
    }
}
