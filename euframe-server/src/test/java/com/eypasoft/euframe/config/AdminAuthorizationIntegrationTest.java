package com.eypasoft.euframe.config;

import com.eypasoft.euframe.admin.controller.AdminDashboardController;
import com.eypasoft.euframe.admin.controller.AdminForumModeratorController;
import com.eypasoft.euframe.admin.controller.AdminGrowthController;
import com.eypasoft.euframe.admin.controller.AdminUserController;
import com.eypasoft.euframe.admin.service.AdminDashboardService;
import com.eypasoft.euframe.admin.service.AdminGrowthService;
import com.eypasoft.euframe.admin.service.AdminUserService;
import com.eypasoft.euframe.common.exception.GlobalExceptionHandler;
import com.eypasoft.euframe.common.utils.JwtUtil;
import com.eypasoft.euframe.common.utils.TokenBlacklistService;
import com.eypasoft.euframe.forum.application.port.in.ManageForumModeratorsUseCase;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import jakarta.servlet.Filter;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Uses the production URL rules, JWT filter and method-security proxies together. */
class AdminAuthorizationIntegrationTest {
    private AnnotationConfigWebApplicationContext context;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        org.springframework.boot.test.util.TestPropertyValues.of(
                "jwt.secret=0123456789abcdef0123456789abcdef", "jwt.expiration=60000",
                "jwt.issuer=euframe", "jwt.audience=euframe-web").applyTo(context);
        context.register(TestConfiguration.class);
        context.refresh();
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        if (context != null) context.close();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ANONYMOUS", "USER", "MERCHANT", "EDITOR", "ADMIN"})
    void roleMatrixProtectsReadAndWriteEndpoints(String role) throws Exception {
        boolean administrator = role.equals("ADMIN");
        boolean editor = administrator || role.equals("EDITOR");
        mvc.perform(as(role, get("/api/admin/dashboard/stats"))).andExpect(status().is(editor ? 200 : 403));
        mvc.perform(as(role, get("/api/admin/growth/levels"))).andExpect(status().is(administrator ? 200 : 403));
        mvc.perform(as(role, get("/api/admin/forum/moderator-applications")))
                .andExpect(status().is(administrator ? 200 : 403));
        mvc.perform(as(role, post("/api/admin/forum/boards/1/moderators")
                .contentType(MediaType.APPLICATION_JSON).content("{\"userId\":\"9007199254740993\"}")))
                .andExpect(status().is(administrator ? 200 : 403));
        mvc.perform(as(role, post("/api/admin/forum/boards/1/moderators/remove")
                .contentType(MediaType.APPLICATION_JSON).content("{\"userId\":\"9007199254740993\"}")))
                .andExpect(status().is(administrator ? 200 : 403));
        mvc.perform(as(role, post("/api/admin/forum/moderator-applications/2/approve")))
                .andExpect(status().is(administrator ? 200 : 403));

        var moderators = context.getBean(ManageForumModeratorsUseCase.class);
        if (administrator) {
            verify(moderators).grant(1L, 9007199254740993L, 42L);
            verify(moderators).revoke(1L, 9007199254740993L, 42L);
            verify(moderators).approveApplication(2L, 42L, null);
        } else {
            verifyNoInteractions(moderators);
        }
    }

    @Test
    void methodSecurityRejectsSensitiveCallsEvenWithoutTheHttpFilterChain() {
        var editor = account("EDITOR");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(editor, null,
                        List.of(new SimpleGrantedAuthority("ROLE_EDITOR"))));
        var moderators = context.getBean(AdminForumModeratorController.class);
        var users = context.getBean(AdminUserController.class);

        assertThatThrownBy(() -> moderators.list(1L)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> users.updateWallet(1L, null, editor)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> users.grantContentAccessPass(1L, null, editor)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> users.revokeContentAccessPass(1L, editor)).isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(context.getBean(ManageForumModeratorsUseCase.class),
                context.getBean(AdminUserService.class));

        var admin = account("ADMIN");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(admin, null,
                        List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        // ADMIN inherits EDITOR in the actual method-security configuration.
        context.getBean(AdminDashboardController.class).getDashboardStats();
        verify(context.getBean(AdminDashboardService.class)).getStats();
    }

    private MockHttpServletRequestBuilder as(String role, MockHttpServletRequestBuilder request) {
        request.header(CookieCsrfFilter.HEADER_NAME, "1");
        if (!role.equals("ANONYMOUS")) {
            when(context.getBean(IdentityAccountDirectory.class).findById(42L))
                    .thenReturn(Optional.of(account(role)));
            request.header("Authorization", "Bearer " + context.getBean(JwtUtil.class).generateToken(42L, 3L));
        }
        return request;
    }

    private static IdentityAccountView account(String role) {
        return new IdentityAccountView(42L, "operator", "Operator", "", "", role, 1, 3L, 1);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @Import({SecurityConfig.class, CookieCsrfFilter.class, JwtAuthenticationFilter.class,
            AdminDashboardController.class, AdminForumModeratorController.class,
            AdminGrowthController.class, AdminUserController.class, GlobalExceptionHandler.class})
    static class TestConfiguration {
        @Bean JwtUtil jwtUtil() {
            return new JwtUtil();
        }
        @Bean IdentityAccountDirectory accounts() { return mock(IdentityAccountDirectory.class); }
        @Bean TokenBlacklistService blacklist() { return mock(TokenBlacklistService.class); }
        @Bean AdminDashboardService dashboard() { return mock(AdminDashboardService.class); }
        @Bean AdminGrowthService growth() { return mock(AdminGrowthService.class); }
        @Bean AdminUserService users() { return mock(AdminUserService.class); }
        @Bean ManageForumModeratorsUseCase moderators() { return mock(ManageForumModeratorsUseCase.class); }
    }
}
