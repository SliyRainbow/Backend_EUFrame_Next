package com.eypasoft.euframe.config;

import jakarta.servlet.http.Cookie;
import com.eypasoft.euframe.server.exception.GlobalExceptionHandler;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.security.JwtUtil;
import com.eypasoft.euframe.security.RateLimiter;
import com.eypasoft.euframe.security.TokenBlacklistService;
import com.eypasoft.euframe.user.api.AccessSessionVerifier;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import com.eypasoft.euframe.user.decoration.adapter.in.web.DecorationShopController;
import com.eypasoft.euframe.user.decoration.adapter.in.web.MyDecorationController;
import com.eypasoft.euframe.user.decoration.application.Appearance;
import com.eypasoft.euframe.user.decoration.application.DecorationShopService.PurchaseCommand;
import com.eypasoft.euframe.user.decoration.application.DecorationShopService;
import com.eypasoft.euframe.user.decoration.application.PurchaseReceipt;
import com.eypasoft.euframe.user.decoration.application.WardrobeService;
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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 系统商城的 URL 门禁，走生产的 {@link SecurityConfig} 与真实过滤器链：
 * 货架与别人穿着的装扮对游客开放、只读；买与穿戴要登录，且只作用于登录的那个人；
 * 购买不带 Idempotency-Key 不受理。
 */
class DecorationAuthorizationTest {
    private static final long VIEWER = 42L;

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
    void visitorsCanBrowseTheShopAndSeeWhatOthersWear() throws Exception {
        when(shop().listForSale(any(), any())).thenReturn(PageResult.empty(0, 24));
        when(wardrobe().appearancesOf(List.of(7L, 8L))).thenReturn(Map.of(7L,
                new Appearance(new Appearance.AvatarFrame(3L, "樱花", "/api/v1/media/9001/content"), null)));

        mvc.perform(anonymous(get("/api/v1/decorations/shop").param("kind", "AVATAR_FRAME")))
                .andExpect(status().isOk());
        mvc.perform(anonymous(get("/api/v1/decorations/appearances").param("userIds", "7,8,7")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data['7'].avatarFrame.imageUrl").value("/api/v1/media/9001/content"));
    }

    @Test
    void visitorsCanNeitherBuyNorWear() throws Exception {
        mvc.perform(anonymous(post("/api/v1/me/decorations/purchases").header("Idempotency-Key", "k")
                        .contentType(MediaType.APPLICATION_JSON).content(purchaseBody())))
                .andExpect(status().isUnauthorized());
        mvc.perform(anonymous(put("/api/v1/me/decorations/equipped")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"itemId\":3}")))
                .andExpect(status().isUnauthorized());
        // 只读的那一段不接受写
        mvc.perform(signedIn(post("/api/v1/decorations/shop"))).andExpect(status().is(403));

        verifyNoInteractions(shop());
    }

    @Test
    void aPurchaseIsMadeForTheSignedInAccountWithItsIdempotencyKey() throws Exception {
        when(shop().purchase(eq(VIEWER), any())).thenReturn(new PurchaseReceipt("D20261004080000abcd1234", 3L,
                WalletAsset.POINTS, 500L, null, null));

        mvc.perform(signedIn(post("/api/v1/me/decorations/purchases").header("Idempotency-Key", "click-1")
                        .contentType(MediaType.APPLICATION_JSON).content(purchaseBody())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.purchaseNo").value("D20261004080000abcd1234"));

        verify(shop()).purchase(VIEWER, new PurchaseCommand(3L, WalletAsset.POINTS, new BigDecimal("500"), "click-1"));
    }

    @Test
    void aPurchaseWithoutAnIdempotencyKeyOrConfirmedPriceIsRefused() throws Exception {
        mvc.perform(signedIn(post("/api/v1/me/decorations/purchases")
                        .contentType(MediaType.APPLICATION_JSON).content(purchaseBody())))
                .andExpect(status().isBadRequest());
        mvc.perform(signedIn(post("/api/v1/me/decorations/purchases").header("Idempotency-Key", "click-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itemId\":3,\"paymentMethod\":\"POINTS\"}")))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(shop());
    }

    @Test
    void aBalancePurchaseReturnsBadRequestWithPaymentMethodUnavailable() throws Exception {
        when(shop().purchase(eq(VIEWER), any()))
                .thenThrow(new BusinessException(400, "wallet.payment_method_unavailable", "装扮商城仅支持积分兑换"));

        mvc.perform(signedIn(post("/api/v1/me/decorations/purchases").header("Idempotency-Key", "balance-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itemId\":3,\"paymentMethod\":\"BALANCE\",\"confirmedPrice\":6.00}")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("wallet.payment_method_unavailable"));
    }

    @Test
    void wearingActsOnTheSignedInAccount() throws Exception {
        when(wardrobe().equip(VIEWER, 3L)).thenReturn(Appearance.NONE);

        mvc.perform(signedIn(put("/api/v1/me/decorations/equipped")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"itemId\":3}")))
                .andExpect(status().isOk());

        verify(wardrobe()).equip(VIEWER, 3L);
    }

    @Test
    void appearancesAreFetchedAPageAtATime() throws Exception {
        String tooMany = LongStream.rangeClosed(1, WardrobeService.MAX_APPEARANCE_BATCH + 1)
                .mapToObj(Long::toString).collect(Collectors.joining(","));

        mvc.perform(anonymous(get("/api/v1/decorations/appearances").param("userIds", tooMany)))
                .andExpect(status().isBadRequest());
        verify(wardrobe(), org.mockito.Mockito.never()).appearancesOf(any());
    }

    private DecorationShopService shop() {
        return context.getBean(DecorationShopService.class);
    }

    private WardrobeService wardrobe() {
        return context.getBean(WardrobeService.class);
    }

    private static String purchaseBody() {
        return "{\"itemId\":3,\"paymentMethod\":\"POINTS\",\"confirmedPrice\":500}";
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
            DecorationShopController.class, MyDecorationController.class, GlobalExceptionHandler.class})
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
        @Bean DecorationShopService shop() { return mock(DecorationShopService.class); }
        @Bean WardrobeService wardrobe() {
            WardrobeService wardrobe = mock(WardrobeService.class);
            when(wardrobe.equip(anyLong(), anyLong())).thenReturn(Appearance.NONE);
            return wardrobe;
        }
        @Bean RateLimiter rateLimiter() { return mock(RateLimiter.class); }
        @Bean static MethodValidationPostProcessor methodValidation() { return new MethodValidationPostProcessor(); }
    }
}
