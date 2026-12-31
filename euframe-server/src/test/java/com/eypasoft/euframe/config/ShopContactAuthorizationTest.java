package com.eypasoft.euframe.config;

import jakarta.servlet.http.Cookie;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.product.adapter.in.web.ShopContactController;
import com.eypasoft.euframe.commerce.product.application.ShopContactService;
import com.eypasoft.euframe.commerce.merchant.adapter.in.web.StorefrontShopController;
import com.eypasoft.euframe.commerce.merchant.application.StorefrontShopService;
import com.eypasoft.euframe.server.exception.GlobalExceptionHandler;
import com.eypasoft.euframe.security.JwtUtil;
import com.eypasoft.euframe.security.RateLimiter;
import com.eypasoft.euframe.security.TokenBlacklistService;
import com.eypasoft.euframe.user.api.AccessSessionVerifier;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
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
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.MethodValidationPostProcessor;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ShopContactAuthorizationTest {
    private AnnotationConfigWebApplicationContext context;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        org.springframework.boot.test.util.TestPropertyValues.of("jwt.secret=0123456789abcdef0123456789abcdef",
                "jwt.expiration=60000", "jwt.issuer=euframe", "jwt.audience=euframe-web").applyTo(context);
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
    void publicShopDoesNotExposeOwnerAndContactRequiresTheAuthenticatedIdentity() throws Exception {
        var service = context.getBean(StorefrontShopService.class);
        var contacts = context.getBean(ShopContactService.class);
        var shop = new StorefrontShopService.ShopView("11", "店铺", "简介", null);
        when(service.get(11)).thenReturn(shop);
        mvc.perform(get("/api/v1/commerce/storefront/shops/11"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.id").value("11"))
                .andExpect(jsonPath("$.data.ownerUserId").doesNotExist());
        mvc.perform(get("/api/v1/commerce/shops/11/contact")).andExpect(status().isUnauthorized());
        verify(contacts, never()).contact(any(), anyLong(), any());
        when(contacts.contact(42L, 11, 101L)).thenReturn(new ShopContactService.ContactView(shop, "21", "店主", null, null));
        String token = context.getBean(JwtUtil.class).generateToken(42L, 3L, 10L);
        mvc.perform(get("/api/v1/commerce/shops/11/contact").param("productId", "101").param("userId", "99")
                .cookie(new Cookie(JwtAuthenticationFilter.AUTH_COOKIE_NAME, token))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value("21"));
        verify(contacts).contact(42L, 11, 101L);
        mvc.perform(get("/api/v1/commerce/shops/11/contact").param("productId", "-1")
                .cookie(new Cookie(JwtAuthenticationFilter.AUTH_COOKIE_NAME, token))).andExpect(status().isBadRequest());
    }

    @Test
    void contactForwardsOrderIdAndRejectsInvalidOrderId() throws Exception {
        var contacts = context.getBean(ShopContactService.class);
        var shop = new StorefrontShopService.ShopView("11", "店铺", "简介", null);
        var order = new ShopContactService.ContactOrder("55", "ORD202611200055", OrderStatus.PAID,
                "https://cdn.example/cover.png", "限定徽章");
        when(contacts.contact(42L, 11, null, 55L))
                .thenReturn(new ShopContactService.ContactView(shop, "21", "店主", null, null, order));
        String token = context.getBean(JwtUtil.class).generateToken(42L, 3L, 10L);

        mvc.perform(get("/api/v1/commerce/shops/11/contact").param("orderId", "55")
                        .cookie(new Cookie(JwtAuthenticationFilter.AUTH_COOKIE_NAME, token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.order.id").value("55"))
                .andExpect(jsonPath("$.data.order.orderNo").value("ORD202611200055"))
                .andExpect(jsonPath("$.data.order.status").value("PAID"))
                .andExpect(jsonPath("$.data.order.coverUrl").value("https://cdn.example/cover.png"))
                .andExpect(jsonPath("$.data.order.summaryTitle").value("限定徽章"));
        verify(contacts).contact(42L, 11, null, 55L);

        mvc.perform(get("/api/v1/commerce/shops/11/contact").param("orderId", "0")
                        .cookie(new Cookie(JwtAuthenticationFilter.AUTH_COOKIE_NAME, token)))
                .andExpect(status().isBadRequest());
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @Import({SecurityConfig.class, CatalogSecurityTestSupport.class, CookieCsrfFilter.class, JwtAuthenticationFilter.class, ShopContactController.class,
            StorefrontShopController.class, GlobalExceptionHandler.class})
    static class Config {
        @Bean JwtUtil jwtUtil() { return new JwtUtil(); }
        @Bean IdentityAccountDirectory accounts() { return mock(IdentityAccountDirectory.class); }
        @Bean AccessSessionVerifier sessions() {
            var verifier = mock(AccessSessionVerifier.class);
            var account = new IdentityAccountView(42L, "buyer", "买家", "", "", "USER", 1, 3L, 1);
            when(verifier.authenticate(42L, 10L, 3L)).thenReturn(Optional.of(
                    new com.eypasoft.euframe.common.security.AuthenticatedSession(account, 10L)));
            return verifier;
        }
        @Bean TokenBlacklistService blacklist() { return mock(TokenBlacklistService.class); }
        @Bean StorefrontShopService shops() { return mock(StorefrontShopService.class); }
        @Bean ShopContactService contacts() { return mock(ShopContactService.class); }
        @Bean RateLimiter rateLimiter() { return mock(RateLimiter.class); }
        @Bean static MethodValidationPostProcessor validation() { return new MethodValidationPostProcessor(); }
    }
}
