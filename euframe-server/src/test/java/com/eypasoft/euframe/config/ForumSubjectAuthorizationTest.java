package com.eypasoft.euframe.config;

import jakarta.servlet.http.Cookie;
import com.eypasoft.euframe.common.exception.GlobalExceptionHandler;
import com.eypasoft.euframe.common.security.AuthenticatedSession;
import com.eypasoft.euframe.common.security.ViewerKeyResolver;
import com.eypasoft.euframe.common.utils.JwtUtil;
import com.eypasoft.euframe.common.utils.RateLimiter;
import com.eypasoft.euframe.common.utils.TokenBlacklistService;
import com.eypasoft.euframe.forum.adapter.in.web.ForumSubjectController;
import com.eypasoft.euframe.forum.adapter.in.web.ForumTopicController;
import com.eypasoft.euframe.forum.application.port.in.ForumSubjectUseCase;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase.Viewer;
import com.eypasoft.euframe.forum.application.port.in.ScoreTopicUseCase;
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
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.Optional;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ForumSubjectAuthorizationTest {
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
    void discoveryAndFilteringResolveCapabilitiesFromTheAuthenticatedSession() throws Exception {
        mvc.perform(get("/api/v1/forum/subjects").param("viewerId", "99").param("vip", "true")).andExpect(status().isOk());
        verify(context.getBean(ForumSubjectUseCase.class)).discover(null, 8, Viewer.GUEST);
        mvc.perform(get("/api/v1/forum/subjects/11")).andExpect(status().isOk());
        verify(context.getBean(ForumSubjectUseCase.class)).get(11, Viewer.GUEST);
        var account = new IdentityAccountView(42L, "reader", "Reader", "", "", "VIP", 1, 3L, 1);
        when(context.getBean(AccessSessionVerifier.class).authenticate(42L, 10L, 3L))
                .thenReturn(Optional.of(new AuthenticatedSession(account, 10L)));
        String token = context.getBean(JwtUtil.class).generateToken(42L, 3L, 10L);
        mvc.perform(get("/api/v1/forum/subjects").param("query", "绘画")
                .cookie(new Cookie(JwtAuthenticationFilter.AUTH_COOKIE_NAME, token)))
                .andExpect(status().isOk());
        verify(context.getBean(ForumSubjectUseCase.class)).discover("绘画", 8, new Viewer(42L, true, false));
        mvc.perform(get("/api/v1/forum/topics").param("subject", "11").param("sort", "newest")
                .cookie(new Cookie(JwtAuthenticationFilter.AUTH_COOKIE_NAME, token)))
                .andExpect(status().isOk());
        verify(context.getBean(ForumTopicUseCase.class)).listTopics(null, ForumTopicUseCase.TopicSort.NEWEST,
                ForumTopicUseCase.TopicFilter.ALL, new Viewer(42L, true, false), null, 20, 11L);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @Import({SecurityConfig.class, CatalogSecurityTestSupport.class, CookieCsrfFilter.class, JwtAuthenticationFilter.class, ForumSubjectController.class,
            ForumTopicController.class, GlobalExceptionHandler.class})
    static class Config {
        @Bean JwtUtil jwtUtil() { return new JwtUtil(); }
        @Bean IdentityAccountDirectory accounts() { return mock(IdentityAccountDirectory.class); }
        @Bean AccessSessionVerifier sessions() { return mock(AccessSessionVerifier.class); }
        @Bean TokenBlacklistService blacklist() { return mock(TokenBlacklistService.class); }
        @Bean ForumSubjectUseCase subjects() { return mock(ForumSubjectUseCase.class); }
        @Bean ForumTopicUseCase topics() { return mock(ForumTopicUseCase.class); }
        @Bean ScoreTopicUseCase scores() { return mock(ScoreTopicUseCase.class); }
        @Bean ViewerKeyResolver viewerKeys() { return mock(ViewerKeyResolver.class); }
        @Bean RateLimiter rateLimiter() { return mock(RateLimiter.class); }
    }
}
