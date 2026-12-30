package com.eypasoft.euframe.config;

import jakarta.servlet.http.Cookie;
import com.eypasoft.euframe.server.exception.GlobalExceptionHandler;
import com.eypasoft.euframe.account.adapter.in.web.AccountRecordsController;
import com.eypasoft.euframe.account.application.AccountRecordsService;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.security.JwtUtil;
import com.eypasoft.euframe.security.RateLimiter;
import com.eypasoft.euframe.security.TokenBlacklistService;
import com.eypasoft.euframe.user.accesspass.adapter.in.web.MyContentPassController;
import com.eypasoft.euframe.user.accesspass.application.ContentPassShopService;
import com.eypasoft.euframe.user.accesspass.application.ContentPassShopService.PurchaseCommand;
import com.eypasoft.euframe.user.accesspass.application.PassOverview;
import com.eypasoft.euframe.user.accesspass.application.PassPurchaseReceipt;
import com.eypasoft.euframe.user.accesspass.application.PassPurchaseHistoryService;
import com.eypasoft.euframe.user.accesspass.domain.PassChange;
import com.eypasoft.euframe.user.accesspass.domain.PassRating;
import com.eypasoft.euframe.user.api.AccessSessionVerifier;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import com.eypasoft.euframe.user.ledger.domain.WalletAsset;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 用户中心买通行证的 URL 门禁，走生产的 {@link SecurityConfig} 与真实过滤器链：
 * 看与买都要登录、只作用于登录的那个人；购买不带 Idempotency-Key、不带确认价不受理；
 * 是否同意「升级后更早到期」与成年声明照原样交给用例，缺省为不同意、未声明。
 */
class ContentPassAuthorizationTest {
    private static final long VIEWER = 42L;

    private AnnotationConfigWebApplicationContext context;
    private MockMvc mvc;

    @Test
    void unifiedAccountRecordsUseOnlyTheAuthenticatedOwner() throws Exception {
        var records = context.getBean(AccountRecordsService.class);
        mvc.perform(anonymous(get("/api/v1/me/orders"))).andExpect(status().isUnauthorized());
        mvc.perform(anonymous(get("/api/v1/me/wallet/records"))).andExpect(status().isUnauthorized());
        verifyNoInteractions(records);
        when(records.orders(eq(VIEWER), any(), any(), any())).thenReturn(PageResult.of(List.of(), new PageWindow(0, 20), 0));
        when(records.wallet(eq(VIEWER), eq("BALANCE"), any())).thenReturn(PageResult.of(List.of(), new PageWindow(0, 20), 0));
        mvc.perform(signedIn(get("/api/v1/me/orders").param("userId", "99"))).andExpect(status().isOk());
        mvc.perform(signedIn(get("/api/v1/me/orders").param("keyword", "Acrylic"))).andExpect(status().isOk());
        mvc.perform(signedIn(get("/api/v1/me/wallet/records").param("userId", "99"))).andExpect(status().isOk());
        verify(records).orders(VIEWER, null, null, new PageWindow(0, 20));
        verify(records).orders(VIEWER, null, "Acrylic", new PageWindow(0, 20));
        verify(records).wallet(VIEWER, "BALANCE", new PageWindow(0, 20));
        mvc.perform(signedIn(get("/api/v1/me/orders").param("size", "1000"))).andExpect(status().isBadRequest());
        mvc.perform(signedIn(get("/api/v1/me/orders").param("keyword", "a".repeat(81)))).andExpect(status().isBadRequest());
    }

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
    void visitorsCanNeitherSeeNorBuyAPass() throws Exception {
        mvc.perform(anonymous(get("/api/v1/me/pass"))).andExpect(status().isUnauthorized());
        mvc.perform(anonymous(post("/api/v1/me/pass/purchases").header("Idempotency-Key", "k")
                        .contentType(MediaType.APPLICATION_JSON).content(purchaseBody(""))))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(shop());
    }

    @Test
    void theOverviewIsTheSignedInAccountsOwn() throws Exception {
        when(shop().overviewOf(VIEWER)).thenReturn(new PassOverview(null, List.of()));

        mvc.perform(signedIn(get("/api/v1/me/pass")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.plans").isArray());

        verify(shop()).overviewOf(VIEWER);
    }

    @Test
    void aPurchaseCarriesTheKeyTheConfirmedPriceAndTheBuyersConsent() throws Exception {
        when(shop().purchase(eq(VIEWER), any())).thenReturn(new PassPurchaseReceipt("P20261005080000abcd1234", 3L,
                PassRating.ADULT, PassChange.UPGRADE, WalletAsset.POINTS, 500L, null, Instant.parse("2026-11-04T08:00:00Z")));

        mvc.perform(signedIn(post("/api/v1/me/pass/purchases").header("Idempotency-Key", "click-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(purchaseBody(",\"acceptShorterPass\":true,\"ageAttested\":true"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.change").value("UPGRADE"));
        mvc.perform(signedIn(post("/api/v1/me/pass/purchases").header("Idempotency-Key", "click-2")
                        .contentType(MediaType.APPLICATION_JSON).content(purchaseBody(""))))
                .andExpect(status().isOk());

        verify(shop()).purchase(VIEWER, new PurchaseCommand(3L, WalletAsset.POINTS, new BigDecimal("500"), true, true, "click-1"));
        verify(shop()).purchase(VIEWER, new PurchaseCommand(3L, WalletAsset.POINTS, new BigDecimal("500"), false, false, "click-2"));
    }

    @Test
    void aPurchaseWithoutAKeyOrAConfirmedPriceIsRefused() throws Exception {
        mvc.perform(signedIn(post("/api/v1/me/pass/purchases")
                        .contentType(MediaType.APPLICATION_JSON).content(purchaseBody(""))))
                .andExpect(status().isBadRequest());
        mvc.perform(signedIn(post("/api/v1/me/pass/purchases").header("Idempotency-Key", "click-1")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"planId\":3,\"paymentMethod\":\"POINTS\"}")))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(shop());
    }

    @Test
    void aBalancePurchaseReturnsBadRequestWithPaymentMethodUnavailable() throws Exception {
        when(shop().purchase(eq(VIEWER), any()))
                .thenThrow(new BusinessException(400, "wallet.payment_method_unavailable", "内容通行证仅支持积分兑换"));

        mvc.perform(signedIn(post("/api/v1/me/pass/purchases").header("Idempotency-Key", "balance-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"planId\":3,\"paymentMethod\":\"BALANCE\",\"confirmedPrice\":6.00,\"ageAttested\":true}")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("wallet.payment_method_unavailable"));
    }

    private ContentPassShopService shop() {
        return context.getBean(ContentPassShopService.class);
    }

    private static String purchaseBody(String extra) {
        return "{\"planId\":3,\"paymentMethod\":\"POINTS\",\"confirmedPrice\":500" + extra + "}";
    }

    private static MockHttpServletRequestBuilder anonymous(MockHttpServletRequestBuilder request) {
        return request.header(CookieCsrfFilter.HEADER_NAME, "1");
    }

    private MockHttpServletRequestBuilder signedIn(MockHttpServletRequestBuilder request) {
        when(context.getBean(IdentityAccountDirectory.class).findById(VIEWER)).thenReturn(Optional.of(
                new IdentityAccountView(VIEWER, "buyer", "Buyer", "", "", "USER", 1, 3L, 1)));
        return anonymous(request)
                .cookie(new Cookie(JwtAuthenticationFilter.AUTH_COOKIE_NAME, context.getBean(JwtUtil.class).generateToken(VIEWER, 3L, 10L)));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @Import({SecurityConfig.class, CatalogSecurityTestSupport.class, CookieCsrfFilter.class, JwtAuthenticationFilter.class,
            MyContentPassController.class, AccountRecordsController.class, GlobalExceptionHandler.class})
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
        @Bean ContentPassShopService shop() { return mock(ContentPassShopService.class); }
        @Bean PassPurchaseHistoryService history() { return mock(PassPurchaseHistoryService.class); }
        @Bean AccountRecordsService accountRecords() { return mock(AccountRecordsService.class); }
        @Bean RateLimiter rateLimiter() { return mock(RateLimiter.class); }
        @Bean static MethodValidationPostProcessor methodValidation() { return new MethodValidationPostProcessor(); }
    }
}
