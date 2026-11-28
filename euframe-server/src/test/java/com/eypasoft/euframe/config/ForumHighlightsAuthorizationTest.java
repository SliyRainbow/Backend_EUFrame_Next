package com.eypasoft.euframe.config;

import jakarta.servlet.http.Cookie;
import com.eypasoft.euframe.admin.controller.AdminForumHighlightsController;
import com.eypasoft.euframe.common.exception.GlobalExceptionHandler;
import com.eypasoft.euframe.common.security.AuthenticatedSession;
import com.eypasoft.euframe.common.utils.JwtUtil;
import com.eypasoft.euframe.common.utils.RateLimiter;
import com.eypasoft.euframe.common.utils.TokenBlacklistService;
import com.eypasoft.euframe.forum.adapter.in.web.ForumHighlightsController;
import com.eypasoft.euframe.forum.application.port.in.ForumHighlightsUseCase;
import com.eypasoft.euframe.user.api.AccessSessionVerifier;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ForumHighlightsAuthorizationTest {
    private AnnotationConfigWebApplicationContext context;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        TestPropertyValues.of("jwt.secret=0123456789abcdef0123456789abcdef", "jwt.expiration=60000",
                "jwt.issuer=euframe", "jwt.audience=euframe-web").applyTo(context);
        context.register(Config.class);
        context.refresh();
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
    }

    @AfterEach
    void close() {
        SecurityContextHolder.clearContext();
        context.close();
    }

    @Test
    void publicReadsAndEditorOnlyWritesUseTheRealSecurityChain() throws Exception {
        mvc.perform(get("/api/v1/forum/highlights")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/admin/forum/highlights")).andExpect(status().isUnauthorized());
        String body = "{\"slots\":[" + IntStream.rangeClosed(1, 5)
                .mapToObj(i -> "{\"position\":" + i + ",\"recommendation\":\"\",\"enabled\":false,\"version\":0}")
                .collect(Collectors.joining(",")) + "]}";
        for (String role : new String[]{"USER", "VIP", "MERCHANT"}) {
            String token = token(role);
            mvc.perform(get("/api/v1/admin/forum/highlights")
                .cookie(new Cookie(JwtAuthenticationFilter.AUTH_COOKIE_NAME, token))).andExpect(status().isForbidden());
            mvc.perform(put("/api/v1/admin/forum/highlights")
                .cookie(new Cookie(JwtAuthenticationFilter.AUTH_COOKIE_NAME, token))
                    .header(CookieCsrfFilter.HEADER_NAME, "1")
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        }
        String editor = token("EDITOR");
        mvc.perform(put("/api/v1/admin/forum/highlights")
                .cookie(new Cookie(JwtAuthenticationFilter.AUTH_COOKIE_NAME, editor))
                .header(CookieCsrfFilter.HEADER_NAME, "1")
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk());
        verify(context.getBean(ForumHighlightsUseCase.class)).replace(any(), eq(42L));
        mvc.perform(get("/api/v1/admin/forum/highlights")
                .cookie(new Cookie(JwtAuthenticationFilter.AUTH_COOKIE_NAME, token("ADMIN")))).andExpect(status().isOk());
        mvc.perform(put("/api/v1/admin/forum/highlights")
                .cookie(new Cookie(JwtAuthenticationFilter.AUTH_COOKIE_NAME, editor))
                .header(CookieCsrfFilter.HEADER_NAME, "1")
                .contentType(MediaType.APPLICATION_JSON).content("{\"slots\":[]}")).andExpect(status().isBadRequest());
    }

    private String token(String role) {
        var account = new IdentityAccountView(42L, "editor", "Editor", "", "", role, 1, 3L, 1);
        when(context.getBean(AccessSessionVerifier.class).authenticate(42L, 10L, 3L))
                .thenReturn(Optional.of(new AuthenticatedSession(account, 10L)));
        return context.getBean(JwtUtil.class).generateToken(42L, 3L, 10L);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @Import({SecurityConfig.class, CatalogSecurityTestSupport.class, CookieCsrfFilter.class, JwtAuthenticationFilter.class, ForumHighlightsController.class,
            AdminForumHighlightsController.class, GlobalExceptionHandler.class})
    static class Config {
        @Bean JwtUtil jwtUtil() { return new JwtUtil(); }
        @Bean IdentityAccountDirectory accounts() { return mock(IdentityAccountDirectory.class); }
        @Bean AccessSessionVerifier sessions() { return mock(AccessSessionVerifier.class); }
        @Bean TokenBlacklistService blacklist() { return mock(TokenBlacklistService.class); }
        @Bean ForumHighlightsUseCase highlights() { return mock(ForumHighlightsUseCase.class); }
        @Bean RateLimiter rateLimiter() { return mock(RateLimiter.class); }
    }
}
