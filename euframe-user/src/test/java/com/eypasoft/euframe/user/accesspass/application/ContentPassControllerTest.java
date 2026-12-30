package com.eypasoft.euframe.user.accesspass.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.security.AuthenticatedSession;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.user.accesspass.adapter.in.web.MyContentPassController;
import com.eypasoft.euframe.user.accesspass.application.port.out.PassPurchaseHistoryPort;
import com.eypasoft.euframe.user.accesspass.domain.PassPlan;
import com.eypasoft.euframe.user.accesspass.domain.PassRating;
import com.eypasoft.euframe.user.api.IdentityAccountView;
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
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@link MyContentPassController} 与真实 {@link ContentPassShopService} 的联动测试：
 * 验证余额支付被拒（400 wallet.payment_method_unavailable）、遗留余额字段在总览中置空、积分兑换正常通过。
 */
class ContentPassControllerTest {

    private static final Instant NOW = Instant.parse("2026-10-05T08:00:00Z");
    private static final long BUYER = 42L;

    private final InMemoryAccessPasses store = new InMemoryAccessPasses();
    private final RecordingWalletPayment wallet = new RecordingWalletPayment();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        ContentPassShopService shop = new ContentPassShopService(
                store, store, store, store, new WalletCheckout(wallet),
                new FixedBusinessClock(NOW), mock(PassPurchaseHistoryPort.class));
        MyContentPassController controller = new MyContentPassController(shop, mock(PassPurchaseHistoryService.class));
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new BusinessExceptionAdvice())
                .setCustomArgumentResolvers(new FixedAuthenticatedUserResolver())
                .build();
    }

    @Test
    void purchaseWithBalanceReturns400EvenWhenLegacyPriceAmountExists() throws Exception {
        PassPlan legacy = store.save(new PassPlan(PassPlan.UNSAVED_ID, "成人月卡", null, PassRating.ADULT, 30,
                new WalletPrice(500L, new BigDecimal("6.00")), true, 0));

        mvc.perform(post("/api/v1/me/pass/purchases")
                        .header("Idempotency-Key", "pass-balance-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"planId\":" + legacy.id()
                                + ",\"paymentMethod\":\"BALANCE\",\"confirmedPrice\":6.00,\"ageAttested\":true}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("wallet.payment_method_unavailable"));

        assertThat(wallet.debits()).isEmpty();
        assertThat(store.purchases()).isEmpty();
    }

    @Test
    void overviewNullsLegacyPriceAmountAndPointsPurchaseSucceeds() throws Exception {
        PassPlan legacy = store.save(new PassPlan(PassPlan.UNSAVED_ID, "成人月卡", null, PassRating.ADULT, 30,
                new WalletPrice(500L, new BigDecimal("6.00")), true, 0));

        mvc.perform(get("/api/v1/me/pass"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.plans[0].pricePoints").value(500))
                .andExpect(jsonPath("$.data.plans[0].priceAmount").value(nullValue()));

        mvc.perform(post("/api/v1/me/pass/purchases")
                        .header("Idempotency-Key", "pass-points-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"planId\":" + legacy.id()
                                + ",\"paymentMethod\":\"POINTS\",\"confirmedPrice\":500,\"ageAttested\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.paymentMethod").value("POINTS"))
                .andExpect(jsonPath("$.data.paidPoints").value(500))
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
