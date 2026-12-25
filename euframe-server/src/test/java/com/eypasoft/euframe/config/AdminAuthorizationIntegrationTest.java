package com.eypasoft.euframe.config;

import jakarta.servlet.http.Cookie;
import com.eypasoft.euframe.admin.controller.AdminAfterSaleController;
import com.eypasoft.euframe.admin.controller.AdminChannelHeroPicksController;
import com.eypasoft.euframe.admin.controller.AdminCommentController;
import com.eypasoft.euframe.admin.controller.AdminContentPassPlanController;
import com.eypasoft.euframe.admin.controller.AdminDashboardController;
import com.eypasoft.euframe.admin.controller.AdminDocumentationController;
import com.eypasoft.euframe.content.api.ManageChannelHeroPicksUseCase;
import com.eypasoft.euframe.content.api.ManageDocumentationUseCase;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.admin.controller.AdminDecorationController;
import com.eypasoft.euframe.admin.controller.AdminForumController;
import com.eypasoft.euframe.admin.controller.AdminForumModeratorController;
import com.eypasoft.euframe.admin.controller.AdminForumTagController;
import com.eypasoft.euframe.admin.controller.AdminGrowthController;
import com.eypasoft.euframe.admin.controller.AdminMerchantController;
import com.eypasoft.euframe.admin.controller.AdminOrderController;
import com.eypasoft.euframe.admin.controller.AdminProductCategoryController;
import com.eypasoft.euframe.admin.controller.AdminProductEvaluationController;
import com.eypasoft.euframe.admin.controller.AdminRecommendationMetricsController;
import com.eypasoft.euframe.admin.controller.AdminRefundController;
import com.eypasoft.euframe.admin.controller.AdminSystemController;
import com.eypasoft.euframe.admin.controller.AdminUserController;
import com.eypasoft.euframe.admin.controller.AdminWithdrawalController;
import com.eypasoft.euframe.admin.service.AdminDashboardService;
import com.eypasoft.euframe.admin.service.AdminForumService;
import com.eypasoft.euframe.admin.service.AdminGrowthService;
import com.eypasoft.euframe.admin.service.AdminUserService;
import com.eypasoft.euframe.commerce.application.port.in.AdministerMerchantUseCase;
import com.eypasoft.euframe.commerce.application.port.in.AdministerProductCategoryUseCase;
import com.eypasoft.euframe.commerce.application.port.in.ArbitrateAfterSaleUseCase;
import com.eypasoft.euframe.commerce.application.port.in.ManageMerchantPayoutsUseCase;
import com.eypasoft.euframe.commerce.application.port.in.ModerateEvaluationUseCase;
import com.eypasoft.euframe.commerce.application.port.in.OverseeCashPaymentsUseCase;
import com.eypasoft.euframe.commerce.application.port.in.OverseeOrdersUseCase;
import com.eypasoft.euframe.server.exception.GlobalExceptionHandler;
import com.eypasoft.euframe.security.JwtUtil;
import com.eypasoft.euframe.security.TokenBlacklistService;
import com.eypasoft.euframe.content.api.ForumImageCatalog;
import com.eypasoft.euframe.content.api.query.MediaAssetCatalogView;
import com.eypasoft.euframe.forum.api.ManageForumModeratorsUseCase;
import com.eypasoft.euframe.forum.api.ManageForumUseCase;
import com.eypasoft.euframe.forum.api.ManageForumTagsUseCase;
import com.eypasoft.euframe.engagement.api.ModerateCommentsUseCase;
import com.eypasoft.euframe.recommendation.api.HomeFeedMetricsQuery;
import com.eypasoft.euframe.system.service.MailTestService;
import com.eypasoft.euframe.system.service.StorageLocationAdminService;
import com.eypasoft.euframe.system.service.SysConfigService;
import com.eypasoft.euframe.user.api.AccessSessionVerifier;
import com.eypasoft.euframe.user.api.ContentPassPlanAdministration;
import com.eypasoft.euframe.user.api.DecorationCatalogAdministration;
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

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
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
        mvc.perform(as(role, get("/api/v1/admin/content/documents"))).andExpect(status().is(editor ? 200 : denied(role)));
        mvc.perform(as(role, delete("/api/v1/admin/content/documents/12").param("version", "3")))
                .andExpect(status().is(editor ? 204 : denied(role)));
        if (editor) verify(context.getBean(ManageDocumentationUseCase.class)).delete(12L, 3L);
        else verifyNoInteractions(context.getBean(ManageDocumentationUseCase.class));
        mvc.perform(as(role, get("/api/v1/admin/content/highlights").param("type", "GAME")))
                .andExpect(status().is(editor ? 200 : denied(role)));
        mvc.perform(as(role, put("/api/v1/admin/content/highlights").param("type", "GAME")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":2,\"items\":[{\"articleId\":\"9007199254740993\",\"recommendation\":\"精选推荐\"}]}")))
                .andExpect(status().is(editor ? 200 : denied(role)));
        var heroPicks = context.getBean(ManageChannelHeroPicksUseCase.class);
        if (editor) {
            verify(heroPicks).getChannelPicks(ArticleType.GAME);
            verify(heroPicks).replaceChannelPicks(
                    ArticleType.GAME,
                    List.of(new ManageChannelHeroPicksUseCase.WritePick(9007199254740993L, "精选推荐")),
                    2L,
                    42L
            );
        } else {
            verifyNoInteractions(heroPicks);
        }
        mvc.perform(as(role, get("/api/v1/admin/dashboard/stats"))).andExpect(status().is(editor ? 200 : denied(role)));
        var images = context.getBean(ForumImageCatalog.class);
        var forum = context.getBean(ManageForumUseCase.class);
        when(images.listTopicImages(88L, 42L, ForumImageCatalog.Scope.SELF, null, null, 30))
                .thenReturn(new MediaAssetCatalogView.Page(List.of(), null));
        mvc.perform(as(role, get("/api/v1/admin/forum/topics/88/media").param("ownerId", "999")))
                .andExpect(status().is(editor ? 200 : denied(role)));
        mvc.perform(as(role, get("/api/v1/admin/forum/topics/88/history").param("page", "2").param("size", "12")))
                .andExpect(status().is(editor ? 200 : denied(role)));
        mvc.perform(as(role, get("/api/v1/admin/forum/replies").param("topicId", "88")))
                .andExpect(status().is(editor ? 200 : denied(role)));
        if (editor) {
            verify(forum).requireRevisableTopic(88L);
            verify(forum).listTopicHistory(88L, 2, 12);
            verify(forum).listReplies("PUBLISHED", 88L, null, null, 1, 20);
            verify(images).listTopicImages(88L, 42L, ForumImageCatalog.Scope.SELF, null, null, 30);
        } else {
            verifyNoInteractions(forum, images);
        }
        mvc.perform(as(role, get("/api/v1/admin/forum/tags"))).andExpect(status().is(editor ? 200 : denied(role)));
        mvc.perform(as(role, delete("/api/v1/admin/forum/tags/88"))).andExpect(status().is(editor ? 204 : denied(role)));
        if (editor) {
            verify(context.getBean(ManageForumTagsUseCase.class)).listTags(
                    ManageForumTagsUseCase.TagListFilter.TOPIC, null, 1, 20);
            verify(context.getBean(ManageForumTagsUseCase.class)).deleteTag(88L, 42L);
        } else {
            verifyNoInteractions(context.getBean(ManageForumTagsUseCase.class));
        }
        mvc.perform(as(role, get("/api/v1/admin/growth/levels"))).andExpect(status().is(administrator ? 200 : denied(role)));
        mvc.perform(as(role, get("/api/v1/admin/forum/moderators/applications")))
                .andExpect(status().is(administrator ? 200 : denied(role)));
        mvc.perform(as(role, post("/api/v1/admin/forum/boards/1/moderators")
                .contentType(MediaType.APPLICATION_JSON).content("{\"userId\":\"9007199254740993\"}")))
                .andExpect(status().is(administrator ? 200 : denied(role)));
        mvc.perform(as(role, post("/api/v1/admin/forum/boards/1/moderators/remove")
                .contentType(MediaType.APPLICATION_JSON).content("{\"userId\":\"9007199254740993\"}")))
                .andExpect(status().is(administrator ? 200 : denied(role)));
        mvc.perform(as(role, post("/api/v1/admin/forum/moderators/applications/2/approve")))
                .andExpect(status().is(administrator ? 200 : denied(role)));

        var moderators = context.getBean(ManageForumModeratorsUseCase.class);
        if (administrator) {
            verify(moderators).grant(1L, 9007199254740993L, 42L);
            verify(moderators).revoke(1L, 9007199254740993L, 42L);
            verify(moderators).approveApplication(2L, 42L, null);
        } else {
            verifyNoInteractions(moderators);
        }
    }

    /** 内容层面的日常管理编辑即可：评论、推荐效果、商品评价；商品本身（分类、上下架、入驻）仍限管理员 */
    @ParameterizedTest
    @ValueSource(strings = {"USER", "EDITOR", "ADMIN"})
    void editorsManageContentButNotTheShop(String role) throws Exception {
        boolean administrator = role.equals("ADMIN");
        boolean editor = administrator || role.equals("EDITOR");
        mvc.perform(as(role, get("/api/v1/admin/comments"))).andExpect(status().is(editor ? 200 : denied(role)));
        mvc.perform(as(role, post("/api/v1/admin/comments/5/delete")
                .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"广告\"}")))
                .andExpect(status().is(editor ? 200 : denied(role)));
        mvc.perform(as(role, get("/api/v1/admin/recommendation/metrics"))).andExpect(status().is(editor ? 200 : denied(role)));
        mvc.perform(as(role, get("/api/v1/admin/commerce/evaluations"))).andExpect(status().is(editor ? 200 : denied(role)));
        mvc.perform(as(role, get("/api/v1/admin/commerce/categories"))).andExpect(status().is(administrator ? 200 : denied(role)));
        // 订单里有买家的收货信息：只给管理员
        mvc.perform(as(role, get("/api/v1/admin/commerce/orders"))).andExpect(status().is(administrator ? 200 : denied(role)));
        mvc.perform(as(role, get("/api/v1/admin/commerce/orders/refunds/pending")))
                .andExpect(status().is(administrator ? 200 : denied(role)));
        // 暂停、关闭店铺会收回经营能力：只给管理员
        mvc.perform(as(role, get("/api/v1/admin/commerce/merchants"))).andExpect(status().is(administrator ? 200 : denied(role)));
        mvc.perform(as(role, post("/api/v1/admin/commerce/merchants/3/suspend")
                .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"售假\"}")))
                .andExpect(status().is(administrator ? 200 : denied(role)));
        // 裁定售后、核对退款都动买家与店铺的钱：只给管理员
        mvc.perform(as(role, get("/api/v1/admin/commerce/claims"))).andExpect(status().is(administrator ? 200 : denied(role)));
        mvc.perform(as(role, post("/api/v1/admin/commerce/claims/4/deny")
                .contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"签收无误\"}")))
                .andExpect(status().is(administrator ? 200 : denied(role)));
        mvc.perform(as(role, get("/api/v1/admin/commerce/refunds"))).andExpect(status().is(administrator ? 200 : denied(role)));
        mvc.perform(as(role, post("/api/v1/admin/commerce/refunds/6/resolve")
                .contentType(MediaType.APPLICATION_JSON).content("{\"refunded\":true,\"note\":\"通道后台已退\"}")))
                .andExpect(status().is(administrator ? 200 : denied(role)));
        // 给店铺打款要看收款账户明文、动店铺的钱：只给管理员
        mvc.perform(as(role, get("/api/v1/admin/commerce/withdrawals"))).andExpect(status().is(administrator ? 200 : denied(role)));
        mvc.perform(as(role, post("/api/v1/admin/commerce/withdrawals/7/payout")))
                .andExpect(status().is(administrator ? 200 : denied(role)));
        mvc.perform(as(role, post("/api/v1/admin/commerce/withdrawals/7/paid")
                .contentType(MediaType.APPLICATION_JSON).content("{\"paymentReference\":\"2026102022001\"}")))
                .andExpect(status().is(administrator ? 200 : denied(role)));
        mvc.perform(as(role, get("/api/v1/admin/commerce/merchants/3/funds")))
                .andExpect(status().is(administrator ? 200 : denied(role)));

        if (editor) verify(context.getBean(ModerateCommentsUseCase.class)).delete(5L, "广告", 42L);
        else verifyNoInteractions(context.getBean(ModerateCommentsUseCase.class));
        if (administrator) verify(context.getBean(AdministerMerchantUseCase.class)).suspend(3L, 42L, "售假");
        else verifyNoInteractions(context.getBean(AdministerMerchantUseCase.class));
        var afterSales = context.getBean(ArbitrateAfterSaleUseCase.class);
        if (administrator) {
            verify(afterSales).deny(4L, 42L, "签收无误");
            verify(afterSales).resolveRefund(6L, 42L, true, "通道后台已退");
        } else {
            verifyNoInteractions(afterSales);
        }
        var payouts = context.getBean(ManageMerchantPayoutsUseCase.class);
        if (administrator) {
            verify(payouts).startPayout(7L, 42L);
            verify(payouts).markPaid(7L, 42L, "2026102022001");
            verify(payouts).fundsOf(3L);
        } else {
            verifyNoInteractions(payouts);
        }
    }

    /** 系统商城（装扮、通行证套餐）的定价关系到钱：只给管理员，编辑与普通用户都进不来 */
    @ParameterizedTest
    @ValueSource(strings = {"ANONYMOUS", "USER", "EDITOR", "ADMIN"})
    void onlyAdministratorsPriceTheSystemShop(String role) throws Exception {
        boolean administrator = role.equals("ADMIN");
        mvc.perform(as(role, get("/api/v1/admin/decorations"))).andExpect(status().is(administrator ? 200 : denied(role)));
        mvc.perform(as(role, get("/api/v1/admin/passes/plans"))).andExpect(status().is(administrator ? 200 : denied(role)));
        mvc.perform(as(role, delete("/api/v1/admin/passes/plans/3"))).andExpect(status().is(administrator ? 204 : denied(role)));

        var plans = context.getBean(ContentPassPlanAdministration.class);
        if (administrator) {
            verify(plans).list();
            verify(plans).delete(3L);
        } else {
            verifyNoInteractions(plans);
            verifyNoInteractions(context.getBean(DecorationCatalogAdministration.class));
        }
    }

    /** 测试邮件会用站点的发信账号真的发出去：只给管理员，编辑能进 /api/v1/admin/system 也不行 */
    @ParameterizedTest
    @ValueSource(strings = {"USER", "EDITOR", "ADMIN"})
    void onlyAdministratorsSendTestMail(String role) throws Exception {
        boolean administrator = role.equals("ADMIN");
        mvc.perform(as(role, post("/api/v1/admin/system/mail/test")
                .contentType(MediaType.APPLICATION_JSON).content("{\"recipient\":\"support@example.test\"}")))
                .andExpect(status().is(administrator ? 200 : denied(role)));

        if (administrator) verify(context.getBean(MailTestService.class)).sendTest("support@example.test");
        else verifyNoInteractions(context.getBean(MailTestService.class));
    }

    /**
     * 没登录和没权限是两回事：没登录 401「请先登录」，登录了但角色不够 403。
     * URL 规则和方法上的 @PreAuthorize 拒绝结果一致，都是标准 Result 信封。
     */
    @Test
    void aVisitorIsAskedToSignInWhileAnAccountWithoutTheRoleIsRefused() throws Exception {
        mvc.perform(as("ANONYMOUS", get("/api/v1/admin/dashboard/stats")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("api.authentication_required"));
        // URL 规则拒绝
        mvc.perform(as("USER", get("/api/v1/admin/dashboard/stats")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.code").value("api.forbidden"));
        // 方法上的 @PreAuthorize 拒绝：编辑能进 /api/v1/admin/system，测试发信只给管理员
        mvc.perform(as("EDITOR", post("/api/v1/admin/system/mail/test")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"recipient\":\"support@example.test\"}")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.code").value("api.forbidden"));
        verifyNoInteractions(context.getBean(MailTestService.class), context.getBean(AdminDashboardService.class));
    }

    @Test
    void methodSecurityRejectsSensitiveCallsEvenWithoutTheHttpFilterChain() {
        var editor = account("EDITOR");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(editor, null,
                        List.of(new SimpleGrantedAuthority("ROLE_EDITOR"))));
        var moderators = context.getBean(AdminForumModeratorController.class);
        var users = context.getBean(AdminUserController.class);
        var withdrawals = context.getBean(AdminWithdrawalController.class);

        assertThatThrownBy(() -> moderators.list(1L)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> users.updateWallet(1L, null, editor)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> users.grantContentAccessPass(1L, null, editor)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> users.revokeContentAccessPass(1L, editor)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> withdrawals.startPayout(7L, editor)).isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(context.getBean(ManageForumModeratorsUseCase.class),
                context.getBean(AdminUserService.class), context.getBean(ManageMerchantPayoutsUseCase.class));

        var admin = account("ADMIN");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(admin, null,
                        List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        // ADMIN inherits EDITOR in the actual method-security configuration.
        context.getBean(AdminDashboardController.class).getDashboardStats();
        verify(context.getBean(AdminDashboardService.class)).getStats();
    }

    /** 被拒时的状态码：没登录要先登录（401），登录了但角色不够是无权操作（403） */
    private static int denied(String role) {
        return role.equals("ANONYMOUS") ? 401 : 403;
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
        return new IdentityAccountView(42L, "operator", "Operator", "", "", role, 1, 3L, 1);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @Import({SecurityConfig.class, CatalogSecurityTestSupport.class, CookieCsrfFilter.class, JwtAuthenticationFilter.class,
            AdminDashboardController.class, AdminForumModeratorController.class, AdminForumTagController.class,
            AdminForumController.class, AdminForumService.class,
            AdminDocumentationController.class,
            AdminChannelHeroPicksController.class,
            AdminGrowthController.class, AdminUserController.class, AdminCommentController.class,
            AdminRecommendationMetricsController.class, AdminProductEvaluationController.class,
            AdminProductCategoryController.class, AdminMerchantController.class, AdminOrderController.class,
            AdminAfterSaleController.class, AdminRefundController.class, AdminWithdrawalController.class,
            AdminSystemController.class, AdminDecorationController.class, AdminContentPassPlanController.class,
            GlobalExceptionHandler.class})
    static class TestConfiguration {
        @Bean JwtUtil jwtUtil() {
            return new JwtUtil();
        }
        @Bean IdentityAccountDirectory accounts() { return mock(IdentityAccountDirectory.class); }
        @Bean AccessSessionVerifier sessions(IdentityAccountDirectory accounts) {
            var verifier = mock(AccessSessionVerifier.class);
            when(verifier.authenticate(42L, 10L, 3L)).thenAnswer(call -> accounts.findById(42L)
                    .map(account -> new com.eypasoft.euframe.common.security.AuthenticatedSession(account, 10L)));
            return verifier;
        }
        @Bean TokenBlacklistService blacklist() { return mock(TokenBlacklistService.class); }
        @Bean AdminDashboardService dashboard() { return mock(AdminDashboardService.class); }
        @Bean ManageDocumentationUseCase documentation() { return mock(ManageDocumentationUseCase.class); }
        @Bean ManageChannelHeroPicksUseCase heroPicks() { return mock(ManageChannelHeroPicksUseCase.class); }
        @Bean AdminGrowthService growth() { return mock(AdminGrowthService.class); }
        @Bean AdminUserService users() { return mock(AdminUserService.class); }
        @Bean ManageForumModeratorsUseCase moderators() { return mock(ManageForumModeratorsUseCase.class); }
        @Bean ManageForumUseCase forum() { return mock(ManageForumUseCase.class); }
        @Bean ForumImageCatalog forumImages() { return mock(ForumImageCatalog.class); }
        @Bean ManageForumTagsUseCase forumTags() { return mock(ManageForumTagsUseCase.class); }
        @Bean ModerateCommentsUseCase comments() { return mock(ModerateCommentsUseCase.class); }
        @Bean HomeFeedMetricsQuery metrics() { return mock(HomeFeedMetricsQuery.class); }
        @Bean ModerateEvaluationUseCase evaluations() { return mock(ModerateEvaluationUseCase.class); }
        @Bean AdministerProductCategoryUseCase categories() { return mock(AdministerProductCategoryUseCase.class); }
        @Bean AdministerMerchantUseCase merchants() { return mock(AdministerMerchantUseCase.class); }
        @Bean OverseeOrdersUseCase orders() { return mock(OverseeOrdersUseCase.class); }
        @Bean OverseeCashPaymentsUseCase payments() { return mock(OverseeCashPaymentsUseCase.class); }
        @Bean ArbitrateAfterSaleUseCase afterSales() { return mock(ArbitrateAfterSaleUseCase.class); }
        @Bean ManageMerchantPayoutsUseCase payouts() { return mock(ManageMerchantPayoutsUseCase.class); }
        @Bean DecorationCatalogAdministration decorations() { return mock(DecorationCatalogAdministration.class); }
        @Bean ContentPassPlanAdministration passPlans() { return mock(ContentPassPlanAdministration.class); }
        @Bean SysConfigService configs() { return mock(SysConfigService.class); }
        @Bean StorageLocationAdminService storage() { return mock(StorageLocationAdminService.class); }
        @Bean MailTestService mailTest() { return mock(MailTestService.class); }
    }
}
