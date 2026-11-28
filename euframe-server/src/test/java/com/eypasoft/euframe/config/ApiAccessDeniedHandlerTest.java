package com.eypasoft.euframe.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

/** 登录了但没权限：HTTP 403 + 标准信封，框架的英文原始消息不下发 */
class ApiAccessDeniedHandlerTest {

    @AfterEach
    void resetLocale() {
        LocaleContextHolder.resetLocaleContext();
    }

    @Test
    void anAccountWithoutTheRightIsRefusedWithoutLeakingTheFrameworkMessage() throws Exception {
        LocaleContextHolder.setLocale(Locale.SIMPLIFIED_CHINESE);
        var response = new MockHttpServletResponse();

        new ApiAccessDeniedHandler().handle(new MockHttpServletRequest("GET", "/api/v1/admin/users"), response,
                new AccessDeniedException("Access is denied"));

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentType()).startsWith("application/problem+json");
        String raw = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(raw).doesNotContain("Access is denied");
        JsonNode body = new ObjectMapper().readTree(raw);
        assertThat(body.get("status").asInt()).isEqualTo(403);
        assertThat(body.get("code").asText()).isEqualTo("api.forbidden");
        assertThat(body.get("detail").asText()).isEqualTo("无权执行当前操作");
    }
}
