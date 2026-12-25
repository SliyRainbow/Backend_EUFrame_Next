package com.eypasoft.euframe.config;

import jakarta.servlet.http.Cookie;
import com.eypasoft.euframe.server.exception.GlobalExceptionHandler;
import com.eypasoft.euframe.security.JwtUtil;
import com.eypasoft.euframe.security.TokenBlacklistService;
import com.eypasoft.euframe.content.api.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.discovery.feed.following.adapter.in.web.FollowingFeedController;
import com.eypasoft.euframe.discovery.feed.following.application.port.in.FollowingTimelineFilter;
import com.eypasoft.euframe.discovery.feed.following.application.port.in.FollowingViewer;
import com.eypasoft.euframe.discovery.feed.following.application.port.in.GetFollowingTimelineUseCase;
import com.eypasoft.euframe.discovery.feed.following.application.port.in.SuggestCreatorsUseCase;
import com.eypasoft.euframe.discovery.feed.following.application.query.FollowingTimelineView;
import com.eypasoft.euframe.user.api.AccessSessionVerifier;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 关注频道的 URL 门禁，走的是生产的 {@link SecurityConfig} 与真实过滤器链。
 *
 * <p>这两条路径按查看者的关注关系计算，游客没有可看的东西——一旦匹配规则被改松，
 * 拿空主体去查别人的关注就会成为可能，所以门禁本身要有测试盯着。</p>
 */
class FollowingFeedAuthorizationTest {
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
    void anonymousCallersAreTurnedAwayBeforeAnyQueryRuns() throws Exception {
        mvc.perform(as("ANONYMOUS", get("/api/v1/feed/following"))).andExpect(status().isUnauthorized());
        mvc.perform(as("ANONYMOUS", get("/api/v1/feed/following/suggestions"))).andExpect(status().isUnauthorized());

        verifyNoInteractions(context.getBean(GetFollowingTimelineUseCase.class),
                context.getBean(SuggestCreatorsUseCase.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"USER", "VIP", "MERCHANT", "EDITOR", "ADMIN"})
    void anySignedInAccountMayReadItsOwnFollowingFeed(String role) throws Exception {
        mvc.perform(as(role, get("/api/v1/feed/following"))).andExpect(status().isOk());
        mvc.perform(as(role, get("/api/v1/feed/following/suggestions"))).andExpect(status().isOk());
    }

    @Test
    void theViewerIsTakenFromTheLoginRatherThanTheRequest() throws Exception {
        mvc.perform(as("VIP", get("/api/v1/feed/following"))).andExpect(status().isOk());

        var captor = org.mockito.ArgumentCaptor.forClass(FollowingViewer.class);
        org.mockito.Mockito.verify(context.getBean(GetFollowingTimelineUseCase.class))
                .timeline(captor.capture(), any(), anyInt(), any());
        assertThat(captor.getValue().userId()).isEqualTo(42L);
        assertThat(captor.getValue().forumViewer().vip()).isTrue();
        assertThat(captor.getValue().contentRating()).isEqualTo(ContentRating.TEEN);
    }

    @Test
    void theSourceFilterBindsToTheTimelineSourcesAndRejectsAnythingElse() throws Exception {
        mvc.perform(as("USER", get("/api/v1/feed/following").param("source", "FORUM_TOPIC"))).andExpect(status().isOk());
        org.mockito.Mockito.verify(context.getBean(GetFollowingTimelineUseCase.class))
                .timeline(any(), any(), anyInt(), org.mockito.ArgumentMatchers.eq(new FollowingTimelineFilter(
                        com.eypasoft.euframe.discovery.feed.following.domain.TimelineSource.FORUM_TOPIC, null)));

        mvc.perform(as("USER", get("/api/v1/feed/following").param("source", "EVERYTHING")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void theAuthorFilterBindsToAnAccountIdAndRejectsAnythingElse() throws Exception {
        mvc.perform(as("USER", get("/api/v1/feed/following").param("author", "11"))).andExpect(status().isOk());
        org.mockito.Mockito.verify(context.getBean(GetFollowingTimelineUseCase.class))
                .timeline(any(), any(), anyInt(), org.mockito.ArgumentMatchers.eq(new FollowingTimelineFilter(null, 11L)));

        mvc.perform(as("USER", get("/api/v1/feed/following").param("author", "someone")))
                .andExpect(status().isBadRequest());
    }

    private MockHttpServletRequestBuilder as(String role, MockHttpServletRequestBuilder request) {
        request.header(CookieCsrfFilter.HEADER_NAME, "1");
        if (!role.equals("ANONYMOUS")) {
            when(context.getBean(IdentityAccountDirectory.class).findById(42L))
                    .thenReturn(Optional.of(account(role)));
            request.cookie(new Cookie(JwtAuthenticationFilter.AUTH_COOKIE_NAME, context.getBean(JwtUtil.class).generateToken(42L, 3L, 10L)));
        }
        return request;
    }

    private static IdentityAccountView account(String role) {
        return new IdentityAccountView(42L, "follower", "Follower", "", "", role, 1, 3L, 1);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @Import({SecurityConfig.class, CatalogSecurityTestSupport.class, CookieCsrfFilter.class, JwtAuthenticationFilter.class,
            FollowingFeedController.class, GlobalExceptionHandler.class})
    static class TestConfiguration {
        @Bean JwtUtil jwtUtil() { return new JwtUtil(); }
        @Bean IdentityAccountDirectory accounts() { return mock(IdentityAccountDirectory.class); }
        @Bean AccessSessionVerifier sessions(IdentityAccountDirectory accounts) {
            var verifier = mock(AccessSessionVerifier.class);
            when(verifier.authenticate(42L, 10L, 3L)).thenAnswer(call -> accounts.findById(42L)
                    .map(account -> new com.eypasoft.euframe.common.security.AuthenticatedSession(account, 10L)));
            return verifier;
        }
        @Bean TokenBlacklistService blacklist() { return mock(TokenBlacklistService.class); }
        @Bean GetViewerContentRatingUseCase ratings() { return viewer -> ContentRating.TEEN; }
        @Bean GetFollowingTimelineUseCase timeline() {
            var useCase = mock(GetFollowingTimelineUseCase.class);
            when(useCase.timeline(any(), any(), anyInt(), any())).thenReturn(FollowingTimelineView.Page.empty(false));
            return useCase;
        }
        @Bean SuggestCreatorsUseCase suggestions() {
            var useCase = mock(SuggestCreatorsUseCase.class);
            when(useCase.suggest(any(), anyInt())).thenReturn(List.of());
            return useCase;
        }
    }
}
