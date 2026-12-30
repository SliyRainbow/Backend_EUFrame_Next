package com.eypasoft.euframe.user.decoration.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.security.AuthenticatedSession;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.user.api.DecorationKind;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import com.eypasoft.euframe.user.decoration.adapter.in.web.DecorationShopController;
import com.eypasoft.euframe.user.decoration.adapter.in.web.MyDecorationController;
import com.eypasoft.euframe.user.decoration.domain.CatalogItem;
import com.eypasoft.euframe.user.decoration.domain.DecorationLook;
import com.eypasoft.euframe.user.ledger.application.RecordingWalletPayment;
import com.eypasoft.euframe.user.ledger.application.WalletCheckout;
import com.eypasoft.euframe.user.ledger.domain.WalletPrice;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@link MyDecorationController} / {@link DecorationShopController} 与真实 {@link DecorationShopService} 的联动测试：
 * 验证余额支付被拒（400 wallet.payment_method_unavailable）、遗留余额字段在货架视图中置空、积分兑换正常通过。
 */
class DecorationControllerTest {

    private static final Instant NOW = Instant.parse("2026-10-04T08:00:00Z");
    private static final long BUYER = 42L;

    private final InMemoryDecorations store = new InMemoryDecorations();
    private final RecordingWalletPayment wallet = new RecordingWalletPayment();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        DecorationShopService shop = new DecorationShopService(
                store, store, store, new WalletCheckout(wallet), Clock.fixed(NOW, ZoneOffset.UTC));
        WardrobeService wardrobe = mock(WardrobeService.class);
        mvc = MockMvcBuilders.standaloneSetup(
                        new MyDecorationController(wardrobe, shop),
                        new DecorationShopController(shop, wardrobe))
                .setControllerAdvice(new BusinessExceptionAdvice())
                .setCustomArgumentResolvers(new FixedAuthenticatedUserResolver())
                .build();
    }

    @Test
    void purchaseWithBalanceReturns400EvenWhenLegacyPriceAmountExists() throws Exception {
        CatalogItem legacy = store.save(new CatalogItem(CatalogItem.UNSAVED_ID, DecorationKind.USER_TITLE, "元老", null,
                new DecorationLook.Title("元老", "#c27c00"), new WalletPrice(300L, new BigDecimal("6.00")), 30, true, 0));

        mvc.perform(post("/api/v1/me/decorations/purchases")
                        .header("Idempotency-Key", "deco-balance-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itemId\":" + legacy.id() + ",\"paymentMethod\":\"BALANCE\",\"confirmedPrice\":6.00}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("wallet.payment_method_unavailable"));

        assertThat(wallet.debits()).isEmpty();
        assertThat(store.purchases()).isEmpty();
    }

    @Test
    void shopViewNullsLegacyPriceAmountAndPointsPurchaseSucceeds() throws Exception {
        CatalogItem legacy = store.save(new CatalogItem(CatalogItem.UNSAVED_ID, DecorationKind.USER_TITLE, "元老", null,
                new DecorationLook.Title("元老", "#c27c00"), new WalletPrice(300L, new BigDecimal("6.00")), 30, true, 0));

        mvc.perform(get("/api/v1/decorations/shop"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].pricePoints").value(300))
                .andExpect(jsonPath("$.data.content[0].priceAmount").value(nullValue()));

        mvc.perform(post("/api/v1/me/decorations/purchases")
                        .header("Idempotency-Key", "deco-points-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itemId\":" + legacy.id() + ",\"paymentMethod\":\"POINTS\",\"confirmedPrice\":300}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.paymentMethod").value("POINTS"))
                .andExpect(jsonPath("$.data.paidPoints").value(300))
                .andExpect(jsonPath("$.data.paidAmount").value(nullValue()));
    }

    private static final class FixedAuthenticatedUserResolver implements HandlerMethodArgumentResolver {
        @Override
        public boolean supportsParameter(MethodParameter parameter) {
            return AuthenticatedUser.class.isAssignableFrom(parameter.getParameterType());
        }

        @Override
        public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
                                      NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
            return new AuthenticatedSession(
                    new IdentityAccountView(BUYER, "buyer", "Buyer", "", "", "USER", 1, 3L, 1), 10L);
        }
    }

    @RestControllerAdvice
    private static final class BusinessExceptionAdvice {
        @ExceptionHandler(BusinessException.class)
        ResponseEntity<Map<String, Object>> handle(BusinessException e) {
            return ResponseEntity.status(e.getStatus()).body(Map.of(
                    "status", e.getStatus(),
                    "code", e.getMessageKey(),
                    "message", e.getMessage()
            ));
        }
    }
}
