package com.eypasoft.euframe.config;

import jakarta.servlet.http.Cookie;
import com.eypasoft.euframe.server.exception.GlobalExceptionHandler;
import com.eypasoft.euframe.security.JwtUtil;
import com.eypasoft.euframe.security.TokenBlacklistService;
import com.eypasoft.euframe.content.api.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.api.query.ContentScope;
import com.eypasoft.euframe.recommendation.engine.adapter.in.web.RecommendationController;
import com.eypasoft.euframe.recommendation.engine.adapter.in.web.RecommendationExplanationController;
import com.eypasoft.euframe.recommendation.engine.adapter.in.web.RelatedContentController;
import com.eypasoft.euframe.recommendation.engine.application.port.in.ExplainRecommendationsUseCase;
import com.eypasoft.euframe.recommendation.engine.application.port.in.GetRecommendationsUseCase;
import com.eypasoft.euframe.recommendation.engine.application.port.in.GetRelatedContentUseCase;
import com.eypasoft.euframe.recommendation.engine.application.port.in.RecommendationViewer;
import com.eypasoft.euframe.recommendation.engine.application.port.in.RecordRecommendationExposureUseCase;
import com.eypasoft.euframe.recommendation.engine.application.query.RecommendationPage;
import com.eypasoft.euframe.recommendation.feedback.adapter.in.web.RecommendationFeedbackController;
import com.eypasoft.euframe.recommendation.feedback.application.port.in.ManageRecommendationFeedbackUseCase;
import com.eypasoft.euframe.recommendation.history.adapter.in.web.ViewHistoryController;
import com.eypasoft.euframe.recommendation.history.application.port.in.ManageViewHistoryUseCase;
import com.eypasoft.euframe.recommendation.history.application.query.ViewHistoryView;
import com.eypasoft.euframe.recommendation.interest.adapter.in.web.InterestController;
import com.eypasoft.euframe.recommendation.interest.application.port.in.ManageInterestsUseCase;
import com.eypasoft.euframe.recommendation.privacy.adapter.in.web.PrivacySettingController;
import com.eypasoft.euframe.recommendation.privacy.application.port.in.ManagePrivacySettingUseCase;
import com.eypasoft.euframe.recommendation.privacy.domain.PrivacySetting;
import com.eypasoft.euframe.user.api.AccessSessionVerifier;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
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

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 推荐、浏览历史、隐私开关、不感兴趣、兴趣的 URL 门禁，走的是生产的 {@link SecurityConfig} 与真实过滤器链。
 *
 * <p>对游客放行的只有首页推荐和详情页相关推荐两个精确路径；其余子路径（隐私开关、不感兴趣、兴趣、画像）
 * 和浏览历史都是个人数据，匹配规则哪天被写宽，游客就能读写别人的东西——门禁本身要有测试盯着。</p>
 */
class RecommendationAuthorizationTest {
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
    void guestsMayReadRecommendationsButNothingPersonal() throws Exception {
        mvc.perform(as("ANONYMOUS", get("/api/v1/recommendations"))).andExpect(status().isOk());

        mvc.perform(as("ANONYMOUS", get("/api/v1/me/history"))).andExpect(status().isUnauthorized());
        mvc.perform(as("ANONYMOUS", put("/api/v1/me/history/5"))).andExpect(status().isUnauthorized());
        mvc.perform(as("ANONYMOUS", delete("/api/v1/me/history/5"))).andExpect(status().isUnauthorized());
        mvc.perform(as("ANONYMOUS", delete("/api/v1/me/history"))).andExpect(status().isUnauthorized());
        mvc.perform(as("ANONYMOUS", get("/api/v1/recommendations/privacy"))).andExpect(status().isUnauthorized());
        mvc.perform(as("ANONYMOUS", json(put("/api/v1/recommendations/privacy"),
                "{\"historyEnabled\":false,\"personalizedEnabled\":false}"))).andExpect(status().isUnauthorized());
        mvc.perform(as("ANONYMOUS", put("/api/v1/recommendations/feedback/articles/5"))).andExpect(status().isUnauthorized());
        mvc.perform(as("ANONYMOUS", get("/api/v1/recommendations/feedback/tags"))).andExpect(status().isUnauthorized());
        mvc.perform(as("ANONYMOUS", get("/api/v1/recommendations/interests"))).andExpect(status().isUnauthorized());
        mvc.perform(as("ANONYMOUS", json(put("/api/v1/recommendations/interests"), "{\"tagIds\":[3]}")))
                .andExpect(status().isUnauthorized());
        mvc.perform(as("ANONYMOUS", get("/api/v1/recommendations/profile"))).andExpect(status().isUnauthorized());
        mvc.perform(as("ANONYMOUS", get("/api/v1/recommendations/targets/5"))).andExpect(status().isUnauthorized());
        mvc.perform(as("ANONYMOUS", json(post("/api/v1/recommendations/exposures"),
                "{\"batchId\":\"11111111-1111-4111-8111-111111111111\",\"articleIds\":[5],\"clicked\":true}")))
                .andExpect(status().isUnauthorized());
        // 相关推荐放行的是精确的一段：多一段就不是它了
        mvc.perform(as("ANONYMOUS", get("/api/v1/recommendations/related/5/extra"))).andExpect(status().isUnauthorized());
        mvc.perform(as("ANONYMOUS", get("/api/v1/recommendations/related/5"))).andExpect(status().isOk());

        verifyNoInteractions(context.getBean(ManageViewHistoryUseCase.class),
                context.getBean(ManagePrivacySettingUseCase.class),
                context.getBean(ManageRecommendationFeedbackUseCase.class),
                context.getBean(ManageInterestsUseCase.class),
                context.getBean(ExplainRecommendationsUseCase.class),
                context.getBean(RecordRecommendationExposureUseCase.class));
        verify(context.getBean(GetRelatedContentUseCase.class)).related(null, 5L, 8, ContentRating.TEEN);
        ArgumentCaptor<RecommendationViewer> viewer = ArgumentCaptor.forClass(RecommendationViewer.class);
        verify(context.getBean(GetRecommendationsUseCase.class)).page(viewer.capture(), any(), anyInt(), any(), eq(ContentScope.ALL));
        assertThat(viewer.getValue().isGuest()).isTrue();
    }

    @Test
    void theViewerIsTakenFromTheLoginRatherThanTheRequest() throws Exception {
        mvc.perform(as("USER", get("/api/v1/recommendations").param("seed", "5"))).andExpect(status().isOk());

        ArgumentCaptor<RecommendationViewer> viewer = ArgumentCaptor.forClass(RecommendationViewer.class);
        verify(context.getBean(GetRecommendationsUseCase.class)).page(viewer.capture(), any(), anyInt(), eq(5L), eq(ContentScope.ALL));
        assertThat(viewer.getValue()).isEqualTo(RecommendationViewer.member(42L, ContentRating.TEEN));
    }

    @Test
    void recommendationScopesAreValidatedAndPassedToTheUseCase() throws Exception {
        mvc.perform(as("USER", get("/api/v1/recommendations").param("type", "video").param("category", "animations")))
                .andExpect(status().isOk());
        verify(context.getBean(GetRecommendationsUseCase.class)).page(any(), any(), anyInt(), any(),
                eq(ContentScope.parse("VIDEO", "animations")));
        mvc.perform(get("/api/v1/recommendations").param("category", "animations")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/recommendations").param("type", "unknown")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/recommendations").param("type", "video").param("category", "../music"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void historyRequestsOnlyEverActOnTheSignedInAccount() throws Exception {
        ManageViewHistoryUseCase history = context.getBean(ManageViewHistoryUseCase.class);

        mvc.perform(as("USER", put("/api/v1/me/history/5"))).andExpect(status().isOk());
        mvc.perform(as("USER", get("/api/v1/me/history"))).andExpect(status().isOk());
        mvc.perform(as("USER", delete("/api/v1/me/history/5"))).andExpect(status().isNoContent());
        mvc.perform(as("USER", delete("/api/v1/me/history"))).andExpect(status().isOk());

        verify(history).record(42L, 5L, ContentRating.TEEN);
        verify(history).page(eq(42L), any(), anyInt(), eq(ContentRating.TEEN), isNull(), isNull());
        verify(history).remove(42L, 5L);
        verify(history).clear(42L);
    }

    @Test
    void historyFiltersAreValidatedAndPassedToTheUseCase() throws Exception {
        ManageViewHistoryUseCase history = context.getBean(ManageViewHistoryUseCase.class);

        mvc.perform(as("USER", get("/api/v1/me/history").param("type", "video").param("keyword", "Starlight")))
                .andExpect(status().isOk());
        verify(history).page(eq(42L), isNull(), eq(20), eq(ContentRating.TEEN),
                eq(com.eypasoft.euframe.content.api.model.ArticleType.VIDEO), eq("Starlight"));

        mvc.perform(as("USER", get("/api/v1/me/history").param("type", "ALL").param("keyword", "  ")))
                .andExpect(status().isOk());
        verify(history).page(eq(42L), isNull(), eq(20), eq(ContentRating.TEEN), isNull(), eq("  "));

        mvc.perform(as("USER", get("/api/v1/me/history").param("type", "unknown")))
                .andExpect(status().isBadRequest());
        mvc.perform(as("USER", get("/api/v1/me/history").param("keyword", "a".repeat(101))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void feedbackInterestsAndExplanationsOnlyEverActOnTheSignedInAccount() throws Exception {
        ManageRecommendationFeedbackUseCase feedback = context.getBean(ManageRecommendationFeedbackUseCase.class);
        ManageInterestsUseCase interests = context.getBean(ManageInterestsUseCase.class);
        ExplainRecommendationsUseCase explanations = context.getBean(ExplainRecommendationsUseCase.class);

        mvc.perform(as("USER", put("/api/v1/recommendations/feedback/articles/5"))).andExpect(status().isNoContent());
        mvc.perform(as("USER", delete("/api/v1/recommendations/feedback/articles/5"))).andExpect(status().isNoContent());
        mvc.perform(as("USER", delete("/api/v1/recommendations/feedback/articles"))).andExpect(status().isOk());
        mvc.perform(as("USER", put("/api/v1/recommendations/feedback/authors/9"))).andExpect(status().isNoContent());
        mvc.perform(as("USER", put("/api/v1/recommendations/feedback/tags/3"))).andExpect(status().isNoContent());
        mvc.perform(as("USER", json(put("/api/v1/recommendations/interests"), "{\"tagIds\":[3,4]}")))
                .andExpect(status().isOk());
        mvc.perform(as("USER", put("/api/v1/recommendations/interests/onboarding"))).andExpect(status().isNoContent());
        mvc.perform(as("USER", delete("/api/v1/recommendations/interests/3"))).andExpect(status().isNoContent());
        mvc.perform(as("USER", get("/api/v1/recommendations/profile"))).andExpect(status().isOk());
        mvc.perform(as("USER", get("/api/v1/recommendations/targets/5"))).andExpect(status().isOk());
        mvc.perform(as("USER", get("/api/v1/recommendations/related/5").param("size", "4"))).andExpect(status().isOk());
        // 前端把 id 当字符串传（雪花 id 超出 JS 的安全整数）
        mvc.perform(as("USER", json(post("/api/v1/recommendations/exposures"),
                "{\"batchId\":\"11111111-1111-4111-8111-111111111111\",\"articleIds\":[\"5\"],\"clicked\":true}")))
                .andExpect(status().isNoContent());

        verify(feedback).dismissArticle(42L, 5L, ContentRating.TEEN);
        verify(feedback).restoreArticle(42L, 5L);
        verify(feedback).restoreAllArticles(42L);
        verify(feedback).muteAuthor(42L, 9L);
        verify(feedback).muteTag(42L, 3L);
        verify(interests).declare(42L, List.of(3L, 4L));
        verify(interests).skipOnboarding(42L);
        verify(interests).removeDeclared(42L, 3L);
        verify(explanations).interestProfile(42L, ContentRating.TEEN);
        verify(explanations).feedbackTargets(42L, 5L, ContentRating.TEEN);
        verify(context.getBean(GetRelatedContentUseCase.class)).related(42L, 5L, 4, ContentRating.TEEN);
        verify(context.getBean(RecordRecommendationExposureUseCase.class)).record(
                RecommendationViewer.member(42L, ContentRating.TEEN), "11111111-1111-4111-8111-111111111111",
                ContentScope.ALL, List.of(5L), true);
    }

    @Test
    void malformedIdsAndPartialSettingsAreRejected() throws Exception {
        mvc.perform(as("USER", put("/api/v1/me/history/0"))).andExpect(status().isBadRequest());
        mvc.perform(as("USER", put("/api/v1/me/history/abc"))).andExpect(status().isBadRequest());
        mvc.perform(as("USER", get("/api/v1/recommendations").param("seed", "-1"))).andExpect(status().isBadRequest());
        // 两项都要给：漏传一项不能被当成「关掉」或「打开」
        mvc.perform(as("USER", json(put("/api/v1/recommendations/privacy"), "{\"historyEnabled\":false}")))
                .andExpect(status().isBadRequest());
        mvc.perform(as("USER", put("/api/v1/recommendations/feedback/articles/0"))).andExpect(status().isBadRequest());
        mvc.perform(as("USER", json(put("/api/v1/recommendations/interests"), "{\"tagIds\":[0]}")))
                .andExpect(status().isBadRequest());
        mvc.perform(as("USER", json(put("/api/v1/recommendations/interests"), "{}"))).andExpect(status().isBadRequest());
        mvc.perform(as("USER", get("/api/v1/recommendations/related/5").param("size", "21")))
                .andExpect(status().isBadRequest());
        // 认不出的理由、缺了理由、非正数的作品 id：不记
        mvc.perform(as("USER", json(post("/api/v1/recommendations/exposures"),
                "{\"articleId\":5,\"reason\":\"HACKED\"}")))
                .andExpect(status().isBadRequest());
        mvc.perform(as("USER", json(post("/api/v1/recommendations/exposures"),
                "{\"articleId\":5}")))
                .andExpect(status().isBadRequest());
        mvc.perform(as("USER", json(post("/api/v1/recommendations/exposures"),
                "{\"articleId\":0,\"reason\":\"TITLE\"}")))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(context.getBean(ManageRecommendationFeedbackUseCase.class),
                context.getBean(ManageInterestsUseCase.class), context.getBean(GetRelatedContentUseCase.class),
                context.getBean(RecordRecommendationExposureUseCase.class));

        mvc.perform(as("USER", json(put("/api/v1/recommendations/privacy"),
                "{\"historyEnabled\":false,\"personalizedEnabled\":true}"))).andExpect(status().isOk());
        verify(context.getBean(ManagePrivacySettingUseCase.class)).update(42L, new PrivacySetting(false, true));
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    @Test
    void exposureRequiresLoginAndAcceptsOnlyBoundedValidArticleIds() throws Exception {
        String body = "{\"batchId\":\"11111111-1111-4111-8111-111111111111\",\"type\":\"game\",\"articleIds\":[5],\"clicked\":false}";
        mvc.perform(as("ANONYMOUS", json(post("/api/v1/recommendations/exposures"), body))).andExpect(status().isUnauthorized());
        mvc.perform(as("USER", json(post("/api/v1/recommendations/exposures"), body))).andExpect(status().isNoContent());
        verify(context.getBean(RecordRecommendationExposureUseCase.class)).record(
                eq(RecommendationViewer.member(42L, ContentRating.TEEN)), eq("11111111-1111-4111-8111-111111111111"),
                eq(new ContentScope(com.eypasoft.euframe.content.api.model.ArticleType.GAME, null)), eq(List.of(5L)), eq(false));
        mvc.perform(as("USER", json(post("/api/v1/recommendations/exposures"), body.replace("[5]", "[]")))).andExpect(status().isBadRequest());
        mvc.perform(as("USER", json(post("/api/v1/recommendations/exposures"), body.replace("[5]", "[-1]")))).andExpect(status().isBadRequest());
    }

    private MockHttpServletRequestBuilder as(String role, MockHttpServletRequestBuilder request) {
        request.header(CookieCsrfFilter.HEADER_NAME, "1");
        if (!role.equals("ANONYMOUS")) {
            when(context.getBean(IdentityAccountDirectory.class).findById(42L))
                    .thenReturn(Optional.of(new IdentityAccountView(42L, "viewer", "Viewer", "", "", role, 1, 3L, 1)));
            request.cookie(new Cookie(JwtAuthenticationFilter.AUTH_COOKIE_NAME, context.getBean(JwtUtil.class).generateToken(42L, 3L, 10L)));
        }
        return request;
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @Import({SecurityConfig.class, CatalogSecurityTestSupport.class, CookieCsrfFilter.class, JwtAuthenticationFilter.class, GlobalExceptionHandler.class,
            RecommendationController.class, ViewHistoryController.class, PrivacySettingController.class,
            RecommendationFeedbackController.class, InterestController.class, RecommendationExplanationController.class,
            RelatedContentController.class})
    static class TestConfiguration {
        /** 控制器类上有 @Validated：参数上的 @Positive 等约束靠方法校验代理生效，生产由 Spring Boot 自动注册 */
        @Bean static MethodValidationPostProcessor methodValidation() { return new MethodValidationPostProcessor(); }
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
        @Bean GetRecommendationsUseCase recommendations() {
            var useCase = mock(GetRecommendationsUseCase.class);
            when(useCase.page(any(), any(), anyInt(), any(), any()))
                    .thenReturn(new RecommendationPage(List.of(), null, false, 20, null, false, List.of()));
            return useCase;
        }
        @Bean RecordRecommendationExposureUseCase exposures() { return mock(RecordRecommendationExposureUseCase.class); }
        @Bean ManageViewHistoryUseCase history() {
            var useCase = mock(ManageViewHistoryUseCase.class);
            when(useCase.page(anyLong(), any(), anyInt(), any(), any(), any()))
                    .thenReturn(new ViewHistoryView.Page(List.of(), null, false, false));
            return useCase;
        }
        @Bean ManageRecommendationFeedbackUseCase feedback() { return mock(ManageRecommendationFeedbackUseCase.class); }
        @Bean ManageInterestsUseCase interests() { return mock(ManageInterestsUseCase.class); }
        @Bean ExplainRecommendationsUseCase explanations() { return mock(ExplainRecommendationsUseCase.class); }
        @Bean GetRelatedContentUseCase related() { return mock(GetRelatedContentUseCase.class); }
        @Bean ManagePrivacySettingUseCase privacy() {
            var useCase = mock(ManagePrivacySettingUseCase.class);
            when(useCase.update(anyLong(), any())).thenAnswer(call -> call.getArgument(1));
            return useCase;
        }
    }
}
