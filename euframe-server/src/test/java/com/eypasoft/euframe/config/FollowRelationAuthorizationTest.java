package com.eypasoft.euframe.config;

import jakarta.servlet.http.Cookie;
import com.eypasoft.euframe.common.exception.GlobalExceptionHandler;
import com.eypasoft.euframe.common.utils.JwtUtil;
import com.eypasoft.euframe.common.utils.RateLimiter;
import com.eypasoft.euframe.common.utils.TokenBlacklistService;
import com.eypasoft.euframe.user.api.AccessSessionVerifier;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import com.eypasoft.euframe.user.identity.adapter.in.web.UserController;
import com.eypasoft.euframe.user.identity.application.FollowRelationService;
import com.eypasoft.euframe.user.identity.application.UserService;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.Optional;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 关注关系写接口的 URL 门禁，走生产的 {@link SecurityConfig} 与真实过滤器链。
 *
 * <p>链尾是 {@code anyRequest().denyAll()}：新增的 HTTP 动词不登记就连登录用户也进不来，
 * 登记错了则可能对游客敞开——两个方向都要钉住。关注者永远取自登录态，不接受请求里指定。</p>
 */
class FollowRelationAuthorizationTest {
    private static final long VIEWER = 42L;
    private static final long CREATOR = 7L;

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
    void anonymousCallersCannotChangeAnyFollowRelation() throws Exception {
        mvc.perform(anonymous(put("/api/v1/users/7/follow"))).andExpect(status().isUnauthorized());
        mvc.perform(anonymous(delete("/api/v1/users/7/follow"))).andExpect(status().isUnauthorized());
        mvc.perform(anonymous(post("/api/v1/users/7/follow"))).andExpect(status().isUnauthorized());

        verifyNoInteractions(context.getBean(FollowRelationService.class));
    }

    @Test
    void putFollowsOnBehalfOfTheSignedInAccount() throws Exception {
        mvc.perform(signedIn(put("/api/v1/users/7/follow")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.followed").value(true));

        verify(context.getBean(FollowRelationService.class)).follow(VIEWER, CREATOR);
    }

    @Test
    void deleteUnfollowsOnBehalfOfTheSignedInAccount() throws Exception {
        mvc.perform(signedIn(delete("/api/v1/users/7/follow")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.followed").value(false));

        verify(context.getBean(FollowRelationService.class)).unfollow(VIEWER, CREATOR);
    }

    /** 翻转接口已经下线：没有登记的动词落到 denyAll，登录了也进不来。 */
    @Test
    void theRetiredToggleIsClosedEvenForSignedInAccounts() throws Exception {
        mvc.perform(signedIn(post("/api/v1/users/7/follow"))).andExpect(status().is(403));

        verifyNoInteractions(context.getBean(FollowRelationService.class));
    }

    private static MockHttpServletRequestBuilder anonymous(MockHttpServletRequestBuilder request) {
        return request.header(CookieCsrfFilter.HEADER_NAME, "1");
    }

    private MockHttpServletRequestBuilder signedIn(MockHttpServletRequestBuilder request) {
        when(context.getBean(IdentityAccountDirectory.class).findById(VIEWER)).thenReturn(Optional.of(
                new IdentityAccountView(VIEWER, "follower", "Follower", "", "", "USER", 1, 3L, 1)));
        return anonymous(request)
                .cookie(new Cookie(JwtAuthenticationFilter.AUTH_COOKIE_NAME, context.getBean(JwtUtil.class).generateToken(VIEWER, 3L, 10L)));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @Import({SecurityConfig.class, CatalogSecurityTestSupport.class, CookieCsrfFilter.class, JwtAuthenticationFilter.class,
            UserController.class, GlobalExceptionHandler.class})
    static class TestConfiguration {
        @Bean JwtUtil jwtUtil() { return new JwtUtil(); }
        @Bean IdentityAccountDirectory accounts() { return mock(IdentityAccountDirectory.class); }
        @Bean AccessSessionVerifier sessions(IdentityAccountDirectory accounts) {
            var verifier = mock(AccessSessionVerifier.class);
            when(verifier.authenticate(VIEWER, 10L, 3L)).thenAnswer(call -> accounts.findById(VIEWER)
                    .map(account -> new com.eypasoft.euframe.common.security.AuthenticatedSession(account, 10L)));
            return verifier;
        }
        @Bean TokenBlacklistService blacklist() { return mock(TokenBlacklistService.class); }
        @Bean UserService users() { return mock(UserService.class); }
        @Bean FollowRelationService followRelations() { return mock(FollowRelationService.class); }
        @Bean RateLimiter rateLimiter() { return mock(RateLimiter.class); }
    }
}
