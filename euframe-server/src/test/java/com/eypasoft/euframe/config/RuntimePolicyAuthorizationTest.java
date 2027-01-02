package com.eypasoft.euframe.config;

import com.eypasoft.euframe.common.exception.BusinessException;

import com.eypasoft.euframe.server.exception.GlobalExceptionHandler;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedSession;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.security.JwtUtil;
import com.eypasoft.euframe.security.TokenBlacklistService;
import com.eypasoft.euframe.user.api.AccessSessionVerifier;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import jakarta.servlet.Filter;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.Optional;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 验证维护模式、游客浏览开关与功能模块开关三个过滤器的端到端门禁契约。
 */
class RuntimePolicyAuthorizationTest {

    @Test
    void policyReadFailureReturnsServiceUnavailableInsteadOfOpeningTheSite() throws Exception {
        when(settings.maintenance()).thenThrow(new BusinessException(503, "Policy unavailable"));
        mvc.perform(get("/api/v1/content/feed"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.status").value(503));
    }

    private AnnotationConfigWebApplicationContext context;
    private MockMvc mvc;
    private RuntimeSettingsProvider settings;

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        TestPropertyValues.of(
                "jwt.secret=0123456789abcdef0123456789abcdef",
                "jwt.expiration=60000",
                "jwt.issuer=euframe",
                "jwt.audience=euframe-web"
        ).applyTo(context);
        context.register(TestConfiguration.class);
        context.refresh();
        settings = context.getBean(RuntimeSettingsProvider.class);
        resetDefaultStubs(settings);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        if (context != null) context.close();
    }

    @Test
    void maintenanceModeBlocksGuestsUsersAndEditorsWhileAllowingPublicSettingsAuthAndAdmins() throws Exception {
        when(settings.maintenance()).thenReturn(new RuntimeSettingsProvider.MaintenanceSettings(true, "凌晨两点数据库升级"));

        mvc.perform(as("ANONYMOUS", get("/api/v1/content/feed")))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "60"))
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.code").value("system.maintenance_mode"));

        mvc.perform(as("USER", get("/api/v1/content/feed"))).andExpect(status().isServiceUnavailable());
        mvc.perform(as("EDITOR", get("/api/v1/admin/dashboard/stats"))).andExpect(status().isServiceUnavailable());

        // 已登录普通用户仍可读取 /api/v1/me/profile，便于前台维护页识别当前账号并提供切换账号入口
        mvc.perform(as("USER", get("/api/v1/me/profile"))).andExpect(status().isOk());

        // 公开系统设置与登录刷新通道在维护期保持畅通
        mvc.perform(as("ANONYMOUS", get("/api/v1/system/settings"))).andExpect(status().isOk());
        mvc.perform(as("ANONYMOUS", post("/api/v1/auth/login"))).andExpect(status().isOk());
        mvc.perform(as("ANONYMOUS", post("/api/v1/auth/refresh"))).andExpect(status().isOk());
        mvc.perform(as("ANONYMOUS", post("/api/commerce/payments/epay/notify"))).andExpect(status().isOk());

        // 携带会话提示 Cookie 访问管理端接口时交由入口点返回 auth.access_expired，使管理员过期令牌可静默刷新恢复
        mvc.perform(get("/api/v1/admin/dashboard/stats").cookie(new Cookie("euframe_session_hint", "1")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("auth.access_expired"));

        // 超级管理员在维护模式下畅行全站与后台
        mvc.perform(as("ADMIN", get("/api/v1/content/feed"))).andExpect(status().isOk());
        mvc.perform(as("ADMIN", get("/api/v1/admin/dashboard/stats"))).andExpect(status().isOk());
    }

    @Test
    void guestBrowseAndCommunityGuestSwitchesRedirectAnonymousCallersToSignIn() throws Exception {
        when(settings.allowGuestBrowse()).thenReturn(false);

        mvc.perform(as("ANONYMOUS", get("/api/v1/content/feed")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
        mvc.perform(get("/api/v1/content/feed").cookie(new Cookie("euframe_session_hint", "1")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("auth.access_expired"));

        // 登录注册所需的公开配置与协议文档仍允许匿名读取
        mvc.perform(as("ANONYMOUS", get("/api/v1/system/settings"))).andExpect(status().isOk());
        mvc.perform(as("ANONYMOUS", get("/api/v1/content/documents/terms"))).andExpect(status().isOk());
        mvc.perform(as("USER", get("/api/v1/content/feed"))).andExpect(status().isOk());

        // 全站开放游客浏览，但单独关闭论坛游客浏览
        when(settings.allowGuestBrowse()).thenReturn(true);
        when(settings.communityPolicy()).thenReturn(
                new RuntimeSettingsProvider.CommunityPolicy(true, false, false, 0, 0));

        mvc.perform(as("ANONYMOUS", get("/api/v1/content/feed"))).andExpect(status().isOk());
        mvc.perform(as("ANONYMOUS", get("/api/v1/forum/boards"))).andExpect(status().isUnauthorized());
        mvc.perform(as("USER", get("/api/v1/forum/boards"))).andExpect(status().isOk());
    }

    @Test
    void featureModuleFilterBlocksDisabledPublicRoutesWithoutBlockingBackoffice() throws Exception {
        when(settings.featureModules()).thenReturn(new RuntimeSettingsProvider.FeatureModules(
                false, true, true, true, true, false, true, false));

        mvc.perform(as("USER", get("/api/v1/forum/boards")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("system.module_disabled"));
        mvc.perform(as("USER", get("/api/v1/search/overview")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("system.module_disabled"));
        mvc.perform(as("USER", get("/api/v1/content/videos/episodes/12/danmaku")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("system.module_disabled"));

        // 后台治理接口不受前台模块停用影响
        mvc.perform(as("EDITOR", get("/api/v1/admin/forum/topics"))).andExpect(status().isOk());
    }

    @Test
    void featureModuleFilterBlocksMessageUnreadAndConversationsWithoutBlockingNotifications() throws Exception {
        when(settings.featureModules()).thenReturn(new RuntimeSettingsProvider.FeatureModules(
                true, true, true, true, true, true, true, true, true, true, true, true, true, false));

        mvc.perform(as("USER", get("/api/v1/messages/unread")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("system.module_disabled"));
        mvc.perform(as("USER", get("/api/v1/messages/conversations")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("system.module_disabled"));
        mvc.perform(as("USER", post("/api/v1/messages/conversations/2/read")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("system.module_disabled"));
        mvc.perform(as("USER", delete("/api/v1/messages/conversations/2")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("system.module_disabled"));
        mvc.perform(as("USER", get("/api/v1/messages/history")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("system.module_disabled"));
        mvc.perform(as("USER", post("/api/v1/messages/99/recall")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("system.module_disabled"));

        // 站内通知接口（列表、系统/互动分类、未读数、已读标记与免打扰偏好）不受私信模块关闭影响
        mvc.perform(as("USER", get("/api/v1/messages/notifications"))).andExpect(status().isOk());
        mvc.perform(as("USER", get("/api/v1/messages/notifications").param("category", "SYSTEM"))).andExpect(status().isOk());
        mvc.perform(as("USER", get("/api/v1/messages/notifications").param("category", "INTERACTION"))).andExpect(status().isOk());
        mvc.perform(as("USER", get("/api/v1/messages/notifications/unread"))).andExpect(status().isOk());
        mvc.perform(as("USER", post("/api/v1/messages/notifications/10/read"))).andExpect(status().isOk());
        mvc.perform(as("USER", post("/api/v1/messages/notifications/read"))).andExpect(status().isOk());
        mvc.perform(as("USER", get("/api/v1/messages/notifications/preferences"))).andExpect(status().isOk());
        mvc.perform(as("USER", put("/api/v1/messages/notifications/preferences"))).andExpect(status().isOk());
    }

    private static void resetDefaultStubs(RuntimeSettingsProvider settings) {
        when(settings.allowGuestBrowse()).thenReturn(true);
        when(settings.communityPolicy()).thenReturn(RuntimeSettingsProvider.CommunityPolicy.DEFAULTS);
        when(settings.featureModules()).thenReturn(RuntimeSettingsProvider.FeatureModules.ALL_ENABLED);
        when(settings.maintenance()).thenReturn(RuntimeSettingsProvider.MaintenanceSettings.DISABLED);
        when(settings.logoUrl()).thenReturn("");
        when(settings.faviconUrl()).thenReturn("");
    }

    private MockHttpServletRequestBuilder as(String role, MockHttpServletRequestBuilder request) {
        request.header(CookieCsrfFilter.HEADER_NAME, "1");
        if (!"ANONYMOUS".equals(role)) {
            when(context.getBean(IdentityAccountDirectory.class).findById(42L))
                    .thenReturn(Optional.of(new IdentityAccountView(42L, "operator", "Operator", "", "", role, 1, 3L, 1)));
            request.cookie(new Cookie(JwtAuthenticationFilter.AUTH_COOKIE_NAME, context.getBean(JwtUtil.class).generateToken(42L, 3L, 10L)));
        }
        return request;
    }

    @RestController
    static class StubPublicEndpoints {
        @GetMapping("/api/v1/content/feed") ApiData<String> feed() { return new ApiData<>("ok"); }
        @GetMapping("/api/v1/content/documents/terms") ApiData<String> docs() { return new ApiData<>("ok"); }
        @GetMapping("/api/v1/content/videos/episodes/12/danmaku") ApiData<String> danmaku() { return new ApiData<>("ok"); }
        @GetMapping("/api/v1/system/settings") ApiData<String> system() { return new ApiData<>("ok"); }
        @GetMapping("/api/v1/forum/boards") ApiData<String> forum() { return new ApiData<>("ok"); }
        @GetMapping("/api/v1/search/overview") ApiData<String> search() { return new ApiData<>("ok"); }
        @GetMapping("/api/v1/messages/unread") ApiData<String> messagesUnread() { return new ApiData<>("ok"); }
        @GetMapping("/api/v1/messages/conversations") ApiData<String> messagesConversations() { return new ApiData<>("ok"); }
        @PostMapping("/api/v1/messages/conversations/2/read") ApiData<String> messagesConversationRead() { return new ApiData<>("ok"); }
        @DeleteMapping("/api/v1/messages/conversations/2") ApiData<String> messagesConversationHide() { return new ApiData<>("ok"); }
        @GetMapping("/api/v1/messages/history") ApiData<String> messagesHistory() { return new ApiData<>("ok"); }
        @PostMapping("/api/v1/messages/99/recall") ApiData<String> messagesRecall() { return new ApiData<>("ok"); }
        @GetMapping("/api/v1/messages/notifications") ApiData<String> messagesNotifications() { return new ApiData<>("ok"); }
        @GetMapping("/api/v1/messages/notifications/unread") ApiData<String> messagesNotificationsUnread() { return new ApiData<>("ok"); }
        @PostMapping("/api/v1/messages/notifications/10/read") ApiData<String> messagesNotificationRead() { return new ApiData<>("ok"); }
        @PostMapping("/api/v1/messages/notifications/read") ApiData<String> messagesNotificationsReadAll() { return new ApiData<>("ok"); }
        @GetMapping("/api/v1/messages/notifications/preferences") ApiData<String> messagesNotificationsPreferences() { return new ApiData<>("ok"); }
        @PutMapping("/api/v1/messages/notifications/preferences") ApiData<String> messagesNotificationsUpdatePreferences() { return new ApiData<>("ok"); }
        @GetMapping("/api/v1/me/profile") ApiData<String> me() { return new ApiData<>("ok"); }
        @PostMapping("/api/v1/auth/login") ApiData<String> login() { return new ApiData<>("ok"); }
        @PostMapping("/api/v1/auth/refresh") ApiData<String> refresh() { return new ApiData<>("ok"); }
        @PostMapping("/api/commerce/payments/epay/notify") String epay() { return "success"; }
    }

    @RestController
    @PreAuthorize("hasRole('EDITOR')")
    static class StubAdminEndpoints {
        @GetMapping("/api/v1/admin/dashboard/stats") ApiData<String> stats() { return new ApiData<>("ok"); }
        @GetMapping("/api/v1/admin/forum/topics") ApiData<String> forumTopics() { return new ApiData<>("ok"); }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @Import({SecurityConfig.class, CatalogSecurityTestSupport.class, CookieCsrfFilter.class, JwtAuthenticationFilter.class,
            StubPublicEndpoints.class, StubAdminEndpoints.class, GlobalExceptionHandler.class})
    static class TestConfiguration {
        @Bean JwtUtil jwtUtil() { return new JwtUtil(); }
        @Bean IdentityAccountDirectory accounts() { return mock(IdentityAccountDirectory.class); }
        @Bean AccessSessionVerifier sessions(IdentityAccountDirectory accounts) {
            var verifier = mock(AccessSessionVerifier.class);
            when(verifier.authenticate(42L, 10L, 3L)).thenAnswer(call -> accounts.findById(42L)
                    .map(account -> new AuthenticatedSession(account, 10L)));
            return verifier;
        }
        @Bean TokenBlacklistService blacklist() { return mock(TokenBlacklistService.class); }
        @Bean RuntimeSettingsProvider runtimeSettings() { return mock(RuntimeSettingsProvider.class); }
    }
}
