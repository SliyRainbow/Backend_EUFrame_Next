package com.eypasoft.euframe.config;

import jakarta.servlet.http.Cookie;
import com.eypasoft.euframe.common.exception.GlobalExceptionHandler;
import com.eypasoft.euframe.common.utils.JwtUtil;
import com.eypasoft.euframe.common.utils.RateLimiter;
import com.eypasoft.euframe.common.utils.TokenBlacklistService;
import com.eypasoft.euframe.user.api.AccessSessionVerifier;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import com.eypasoft.euframe.user.theme.adapter.in.web.MyThemeController;
import com.eypasoft.euframe.user.theme.application.ThemeService;
import com.eypasoft.euframe.user.theme.application.ThemeView;
import com.eypasoft.euframe.user.theme.domain.HomeLayout;
import com.eypasoft.euframe.user.theme.domain.SidebarLayout;
import com.eypasoft.euframe.user.theme.domain.ThemeBackground;
import com.eypasoft.euframe.user.theme.domain.ThemePalette;
import com.eypasoft.euframe.user.theme.domain.ThemeSettings;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.MethodValidationPostProcessor;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 「我的主题」接口，走生产的 {@link SecurityConfig}、过滤器链与 JSON 读写：
 * 看、存、删都要登录且只动登录的那个人；请求体里的设置原样读成领域记录（缺的取默认、多的忽略），
 * 不合规的值回 400 并带上具体的错误标识，用例一次也不被调用。
 */
class ThemeApiTest {
    private static final long OWNER = 42L;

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

    @Test
    void visitorsHaveNoTheme() throws Exception {
        mvc.perform(anonymous(get("/api/v1/me/theme"))).andExpect(status().isUnauthorized());
        mvc.perform(anonymous(put("/api/v1/me/theme").contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":true,\"settings\":{}}"))).andExpect(status().isUnauthorized());
        mvc.perform(anonymous(delete("/api/v1/me/theme"))).andExpect(status().isUnauthorized());

        verifyNoInteractions(themes());
    }

    @Test
    void theThemeIsTheSignedInAccountsOwn() throws Exception {
        when(themes().themeOf(OWNER)).thenReturn(Optional.empty());
        mvc.perform(signedIn(get("/api/v1/me/theme")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").doesNotExist());

        mvc.perform(signedIn(delete("/api/v1/me/theme"))).andExpect(status().isNoContent());

        verify(themes()).themeOf(OWNER);
        verify(themes()).reset(OWNER);
    }

    @Test
    void theSettingsAreReadAsTheDocumentWithDefaultsForWhatIsMissing() throws Exception {
        ThemeSettings expected = new ThemeSettings(
                new ThemePalette("#2e7d32", null, null, null, null), null, ThemeSettings.Font.SERIF, null,
                new ThemeBackground(ThemeBackground.Style.PATTERN, ThemeBackground.Pattern.STARS, null, null, null, null),
                new SidebarLayout(List.of("music"), null, null,
                        List.of(new SidebarLayout.Shortcut("水区", "/community?board=water", null))),
                null, new HomeLayout(null, null, 5));
        when(themes().save(eq(OWNER), eq(true), any()))
                .thenReturn(new ThemeView(true, ThemeSettings.SCHEMA_VERSION, expected, Instant.parse("2026-10-05T08:00:00Z")));

        mvc.perform(signedIn(put("/api/v1/me/theme").contentType(MediaType.APPLICATION_JSON).content("""
                        {"enabled": true, "settings": {
                          "palette": {"primary": "#2E7D32"},
                          "font": "SERIF",
                          "background": {"style": "PATTERN", "pattern": "STARS", "image": {"url": "/api/v1/media/9001/content"}},
                          "sidebar": {"order": ["music", "music"], "shortcuts": [{"label": "水区", "path": "/community?board=water"}]},
                          "home": {"columns": 5},
                          "somethingNew": {"ignored": true}
                        }}""")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.schemaVersion").value(ThemeSettings.SCHEMA_VERSION))
                .andExpect(jsonPath("$.data.settings.background.pattern").value("STARS"))
                .andExpect(jsonPath("$.data.settings.scale").value(ThemeSettings.SCALE_DEFAULT));

        verify(themes()).save(OWNER, true, expected);
    }

    @Test
    void valuesOutsideTheWhitelistAreRefusedWithTheReason() throws Exception {
        refused("{\"palette\": {\"primary\": \"red;}body{display:none\"}}", "theme.color_invalid");
        refused("{\"background\": {\"style\": \"IMAGE\", \"image\": {\"url\": \"javascript:alert(1)\"}}}", "theme.image_url_invalid");
        refused("{\"sidebar\": {\"shortcuts\": [{\"label\": \"钓鱼\", \"path\": \"//evil.example.com\"}]}}",
                "theme.shortcut_path_invalid");
        refused("{\"home\": {\"hero\": {\"title\": \"换\\n行\"}}}", "theme.hero_title_invalid");
        refused("{\"scale\": 400}", "theme.scale_invalid");

        // 认不得的枚举值、缺了设置：请求格式不对，同样不受理
        mvc.perform(signedIn(put("/api/v1/me/theme").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\": true, \"settings\": {\"font\": \"Comic Sans\"}}")))
                .andExpect(status().isBadRequest());
        mvc.perform(signedIn(put("/api/v1/me/theme").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\": true}")))
                .andExpect(status().isBadRequest());

        verify(themes(), never()).save(anyLong(), anyBoolean(), any());
    }

    private void refused(String settings, String messageKey) throws Exception {
        mvc.perform(signedIn(put("/api/v1/me/theme").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\": true, \"settings\": " + settings + "}")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(messageKey));
    }

    private ThemeService themes() {
        return context.getBean(ThemeService.class);
    }

    private static MockHttpServletRequestBuilder anonymous(MockHttpServletRequestBuilder request) {
        return request.header(CookieCsrfFilter.HEADER_NAME, "1");
    }

    private MockHttpServletRequestBuilder signedIn(MockHttpServletRequestBuilder request) {
        when(context.getBean(IdentityAccountDirectory.class).findById(OWNER)).thenReturn(Optional.of(
                new IdentityAccountView(OWNER, "owner", "Owner", "", "", "USER", 1, 3L, 1)));
        return anonymous(request)
                .cookie(new Cookie(JwtAuthenticationFilter.AUTH_COOKIE_NAME, context.getBean(JwtUtil.class).generateToken(OWNER, 3L, 10L)));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @Import({SecurityConfig.class, CatalogSecurityTestSupport.class, CookieCsrfFilter.class, JwtAuthenticationFilter.class,
            MyThemeController.class, GlobalExceptionHandler.class})
    static class TestConfiguration {
        @Bean JwtUtil jwtUtil() { return new JwtUtil(); }
        @Bean IdentityAccountDirectory accounts() { return mock(IdentityAccountDirectory.class); }
        @Bean AccessSessionVerifier sessions(IdentityAccountDirectory accounts) {
            var verifier = mock(AccessSessionVerifier.class);
            when(verifier.authenticate(OWNER, 10L, 3L)).thenAnswer(call -> accounts.findById(OWNER)
                    .map(account -> new com.eypasoft.euframe.common.security.AuthenticatedSession(account, 10L)));
            return verifier;
        }
        @Bean TokenBlacklistService blacklist() { return mock(TokenBlacklistService.class); }
        @Bean ThemeService themes() { return mock(ThemeService.class); }
        @Bean RateLimiter rateLimiter() { return mock(RateLimiter.class); }
        @Bean static MethodValidationPostProcessor methodValidation() { return new MethodValidationPostProcessor(); }
    }
}
