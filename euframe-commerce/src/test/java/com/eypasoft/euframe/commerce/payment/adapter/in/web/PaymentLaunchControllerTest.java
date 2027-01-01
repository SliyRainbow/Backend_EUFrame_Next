package com.eypasoft.euframe.commerce.payment.adapter.in.web;

import com.eypasoft.euframe.commerce.application.port.in.OrderView;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.order.adapter.in.web.OrderController;
import com.eypasoft.euframe.commerce.order.application.CheckoutService;
import com.eypasoft.euframe.commerce.order.application.OrderLifecycleService;
import com.eypasoft.euframe.commerce.order.application.OrderPaymentService;
import com.eypasoft.euframe.commerce.order.application.OrderQueryService;
import com.eypasoft.euframe.commerce.order.application.OrderShippingService;
import com.eypasoft.euframe.commerce.payment.adapter.out.InMemoryPaymentLaunchTicketStore;
import com.eypasoft.euframe.commerce.payment.application.PaymentForm;
import com.eypasoft.euframe.commerce.payment.application.PaymentLaunchService;
import com.eypasoft.euframe.commerce.payment.application.PaymentService;
import com.eypasoft.euframe.commerce.payment.application.WalletRechargeService;
import com.eypasoft.euframe.commerce.shared.adapter.in.web.CommerceRateGuard;
import com.eypasoft.euframe.common.model.OnlinePaymentChannel;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PaymentLaunchControllerTest {

    private static final long BUYER_ID = 77L;
    private static final ObjectMapper JSON = JsonMapper.builder().build();

    private PaymentService paymentService;
    private OrderPaymentService orderPaymentService;
    private WalletRechargeService rechargeService;
    private PaymentLaunchService launchService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        paymentService = mock(PaymentService.class);
        orderPaymentService = mock(OrderPaymentService.class);
        rechargeService = mock(WalletRechargeService.class);
        CommerceRateGuard rateGuard = mock(CommerceRateGuard.class);
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        when(settings.siteUrl()).thenReturn("https://eqmemory.cn");
        launchService = new PaymentLaunchService(new InMemoryPaymentLaunchTicketStore(), settings);

        OrderController orderController = new OrderController(
                mock(CheckoutService.class),
                orderPaymentService,
                paymentService,
                mock(OrderLifecycleService.class),
                mock(OrderShippingService.class),
                mock(OrderQueryService.class),
                rateGuard,
                launchService);
        PaymentController paymentController = new PaymentController(
                paymentService, rechargeService, rateGuard, launchService);

        mvc = MockMvcBuilders.standaloneSetup(orderController, paymentController)
                .setCustomArgumentResolvers(new FixedUserResolver())
                .build();
    }

    @Test
    void cashOrderPayReturnsLaunchUrlAlongsidePaymentFormAndRendersSingleUseHtml() throws Exception {
        PaymentForm form = new PaymentForm("https://pay.example.com/api/pay/submit", "POST", Map.of(
                "pid", "1001",
                "out_trade_no", "ORD-001-abc12345",
                "name", "立牌 <测试> & \"限定\"",
                "money", "39.90",
                "sign", "signed-value"
        ));
        when(paymentService.initiateCash(BUYER_ID, 12L, OnlinePaymentChannel.ALIPAY, "eypa://payment/return"))
                .thenReturn(new PaymentService.CashPaymentInitiation(sampleOrder(12L), form, "ORD-001-abc12345"));

        String responseBody = mvc.perform(post("/api/v1/commerce/orders/12/pay")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"method\":\"CASH\",\"channel\":\"ALIPAY\",\"returnTarget\":\"eypa://payment/return\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(jsonPath("$.data.order.id").value(12))
                .andExpect(jsonPath("$.data.payment.action").value("https://pay.example.com/api/pay/submit"))
                .andExpect(jsonPath("$.data.payment.method").value("POST"))
                .andExpect(jsonPath("$.data.payment.fields.out_trade_no").value("ORD-001-abc12345"))
                .andExpect(jsonPath("$.data.launchUrl").value(containsString("https://eqmemory.cn/api/v1/commerce/payments/launch/")))
                .andReturn().getResponse().getContentAsString();

        JsonNode data = JSON.readTree(responseBody).path("data");
        String launchUrl = data.path("launchUrl").asText();
        String ticket = launchUrl.substring(launchUrl.lastIndexOf('/') + 1);

        // First GET renders escaped auto-submit HTML with security headers
        mvc.perform(get("/api/v1/commerce/payments/launch/" + ticket))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(header().string("Content-Security-Policy", containsString("form-action https://pay.example.com")))
                .andExpect(content().string(containsString("action=\"https://pay.example.com/api/pay/submit\"")))
                .andExpect(content().string(containsString("value=\"立牌 &lt;测试&gt; &amp; &quot;限定&quot;\"")))
                .andExpect(content().string(containsString("document.getElementById('epay-launch-form').submit();")));

        // Second GET returns 410 Gone (single-use)
        mvc.perform(get("/api/v1/commerce/payments/launch/" + ticket))
                .andExpect(status().isGone())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"));
    }

    @Test
    void walletRechargeInitiationReturnsLaunchUrlAndPreservesExistingFields() throws Exception {
        PaymentForm form = new PaymentForm("https://pay.example.com/api/pay/submit", "POST", Map.of(
                "pid", "1001",
                "out_trade_no", "R20261001000001",
                "money", "50.00",
                "sign", "signed-recharge"
        ));
        when(rechargeService.initiate(BUYER_ID, new BigDecimal("50.00"), OnlinePaymentChannel.WECHAT, null))
                .thenReturn(new WalletRechargeService.RechargeInitiation("R20261001000001", form, new BigDecimal("50.00")));

        String responseBody = mvc.perform(post("/api/v1/commerce/payments/recharges")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":\"50.00\",\"channel\":\"WECHAT\"}"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(jsonPath("$.data.payNo").value("R20261001000001"))
                .andExpect(jsonPath("$.data.payment.action").value("https://pay.example.com/api/pay/submit"))
                .andExpect(jsonPath("$.data.launchUrl").value(containsString("https://eqmemory.cn/api/v1/commerce/payments/launch/")))
                .andReturn().getResponse().getContentAsString();

        String launchUrl = JSON.readTree(responseBody).path("data").path("launchUrl").asText();
        String ticket = launchUrl.substring(launchUrl.lastIndexOf('/') + 1);

        mvc.perform(get("/api/v1/commerce/payments/launch/" + ticket))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(content().string(containsString("value=\"R20261001000001\"")));
    }

    @Test
    void pointsAndBalanceOrderPaymentsRemainBackwardCompatibleWithNullLaunchUrl() throws Exception {
        when(orderPaymentService.payWithPoints(BUYER_ID, 15L)).thenReturn(sampleOrder(15L));

        mvc.perform(post("/api/v1/commerce/orders/15/pay")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"method\":\"POINTS\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.order.id").value(15))
                .andExpect(jsonPath("$.data.payment").value(nullValue()))
                .andExpect(jsonPath("$.data.launchUrl").value(nullValue()));

        verify(orderPaymentService).payWithPoints(BUYER_ID, 15L);
    }

    @Test
    void unknownOrMalformedLaunchTicketReturnsGoneWithNoStoreHeaders() throws Exception {
        mvc.perform(get("/api/v1/commerce/payments/launch/nonexistent-ticket-123456789012345678901234"))
                .andExpect(status().isGone())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"));

        mvc.perform(get("/api/v1/commerce/payments/launch/short"))
                .andExpect(status().isGone())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"));
    }

    @Test
    void batchCashPayReturnsGroupMetadataPaymentFormAndLaunchUrl() throws Exception {
        PaymentForm form = new PaymentForm("https://pay.example.com/api/pay/submit", "POST", Map.of(
                "pid", "1001",
                "out_trade_no", "PG261001080000abcdef",
                "money", "99.80",
                "sign", "signed-group"
        ));
        when(paymentService.initiateBatchCash(BUYER_ID, List.of(12L, 13L), OnlinePaymentChannel.ALIPAY, "eypa://payment/return"))
                .thenReturn(new PaymentService.BatchCashPaymentInitiation(
                        901L, "PG261001080000abcdef", new BigDecimal("99.80"),
                        List.of(12L, 13L), List.of(sampleOrder(12L), sampleOrder(13L)), form));

        String responseBody = mvc.perform(post("/api/v1/commerce/orders/pay/batch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderIds\":[12,13],\"channel\":\"ALIPAY\",\"returnTarget\":\"eypa://payment/return\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(jsonPath("$.data.groupId").value(901))
                .andExpect(jsonPath("$.data.outTradeNo").value("PG261001080000abcdef"))
                .andExpect(jsonPath("$.data.totalAmount").value(99.8))
                .andExpect(jsonPath("$.data.orderIds[0]").value(12))
                .andExpect(jsonPath("$.data.orderIds[1]").value(13))
                .andExpect(jsonPath("$.data.payment.action").value("https://pay.example.com/api/pay/submit"))
                .andExpect(jsonPath("$.data.launchUrl").value(containsString("https://eqmemory.cn/api/v1/commerce/payments/launch/")))
                .andReturn().getResponse().getContentAsString();

        String launchUrl = JSON.readTree(responseBody).path("data").path("launchUrl").asText();
        String ticket = launchUrl.substring(launchUrl.lastIndexOf('/') + 1);
        mvc.perform(get("/api/v1/commerce/payments/launch/" + ticket))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("value=\"PG261001080000abcdef\"")));
    }

    @Test
    void paymentGroupSyncReturnsGroupStatusAndRefreshedOrders() throws Exception {
        when(paymentService.syncPaymentGroup(BUYER_ID, 901L))
                .thenReturn(new PaymentService.PaymentGroupSyncResult(
                        901L, "PG261001080000abcdef",
                        com.eypasoft.euframe.commerce.payment.domain.PaymentGroupStatus.PAID,
                        new BigDecimal("99.80"), Instant.parse("2026-10-01T08:05:00Z"),
                        List.of(12L, 13L), List.of(sampleOrder(12L), sampleOrder(13L))));

        mvc.perform(post("/api/v1/commerce/payments/groups/901/sync"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.groupId").value(901))
                .andExpect(jsonPath("$.data.outTradeNo").value("PG261001080000abcdef"))
                .andExpect(jsonPath("$.data.status").value("PAID"))
                .andExpect(jsonPath("$.data.orderIds[0]").value(12))
                .andExpect(jsonPath("$.data.orderIds[1]").value(13));
    }

    private static OrderView sampleOrder(long orderId) {
        return new OrderView(
                orderId, "202610010001", BUYER_ID, null, null, 11L, "Test Shop", null,
                OrderStatus.PENDING_PAYMENT, PaymentMethod.CASH, new BigDecimal("39.90"), 0L,
                BigDecimal.ZERO, 0L, BigDecimal.ZERO, null, null, null, Instant.parse("2026-10-01T08:00:00Z"),
                List.of(), null
        );
    }

    private static final class FixedUserResolver implements HandlerMethodArgumentResolver {
        @Override
        public boolean supportsParameter(MethodParameter parameter) {
            return AuthenticatedUser.class.isAssignableFrom(parameter.getParameterType());
        }

        @Override
        public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
                                      NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
            return new AuthenticatedUser() {
                @Override public Long getId() { return BUYER_ID; }
                @Override public String getUsername() { return "buyer77"; }
                @Override public String getNickname() { return "Buyer"; }
            };
        }
    }
}
