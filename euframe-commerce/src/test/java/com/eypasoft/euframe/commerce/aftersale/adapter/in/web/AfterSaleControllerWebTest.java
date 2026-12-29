package com.eypasoft.euframe.commerce.aftersale.adapter.in.web;

import com.eypasoft.euframe.commerce.aftersale.application.BuyerAfterSaleService;
import com.eypasoft.euframe.commerce.aftersale.application.MerchantAfterSaleService;
import com.eypasoft.euframe.commerce.aftersale.application.MerchantReturnAddressService;
import com.eypasoft.euframe.commerce.application.port.in.AfterSaleView;
import com.eypasoft.euframe.commerce.domain.AfterSaleStatus;
import com.eypasoft.euframe.commerce.domain.AfterSaleType;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AfterSaleControllerWebTest {

    private static final long BUYER_ID = 21L;
    private static final long SHOPKEEPER_ID = 31L;

    private BuyerAfterSaleService buyerService;
    private MerchantAfterSaleService merchantService;
    private MockMvc buyerMvc;
    private MockMvc merchantMvc;

    @BeforeEach
    void setUp() {
        buyerService = mock(BuyerAfterSaleService.class);
        merchantService = mock(MerchantAfterSaleService.class);
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();

        buyerMvc = MockMvcBuilders.standaloneSetup(new AfterSaleController(buyerService))
                .setCustomArgumentResolvers(principalResolver(BUYER_ID))
                .setValidator(validator)
                .build();
        merchantMvc = MockMvcBuilders.standaloneSetup(
                        new MerchantAfterSaleController(merchantService, mock(MerchantReturnAddressService.class)))
                .setCustomArgumentResolvers(principalResolver(SHOPKEEPER_ID))
                .setValidator(validator)
                .build();
    }

    @Test
    void createClaimSupportsOptionalEvidenceAssetIdsAndTextOnlyPayload() throws Exception {
        AfterSaleView view = sampleView(AfterSaleStatus.REQUESTED);
        when(buyerService.request(anyLong(), anyLong(), any(), any(), any())).thenReturn(view);

        // 带凭证图片
        buyerMvc.perform(post("/api/v1/commerce/claims")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"orderId": 100, "type": "RETURN_AND_REFUND", "reason": "盒损", "evidenceAssetIds": [11, 12]}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.id").value(50L));
        verify(buyerService).request(BUYER_ID, 100L, AfterSaleType.RETURN_AND_REFUND, "盒损", List.of(11L, 12L));

        // 兼容旧版纯文本请求
        buyerMvc.perform(post("/api/v1/commerce/claims")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"orderId": 100, "type": "REFUND_ONLY", "reason": "拍错了"}
                                """))
                .andExpect(status().isCreated());
        verify(buyerService).request(BUYER_ID, 100L, AfterSaleType.REFUND_ONLY, "拍错了", null);

        // 超过 6 张凭证由 Bean Validation 直接拦截 -> 400
        buyerMvc.perform(post("/api/v1/commerce/claims")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"orderId": 100, "type": "REFUND_ONLY", "reason": "盒损", "evidenceAssetIds": [1,2,3,4,5,6,7]}
                                """))
                .andExpect(status().isBadRequest());
    }

    @Test
    void escalateIsBackwardCompatibleWithEmptyBodyAndAcceptsRebuttalOrReason() throws Exception {
        AfterSaleView view = sampleView(AfterSaleStatus.ESCALATED);
        when(buyerService.escalate(anyLong(), anyLong(), any(), any())).thenReturn(view);

        // 1. 旧版客户端：无请求体、无 Content-Type
        buyerMvc.perform(post("/api/v1/commerce/claims/50/escalate"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ESCALATED"));
        verify(buyerService).escalate(eq(BUYER_ID), eq(50L), isNull(), isNull());

        // 2. 空 JSON 对象
        buyerMvc.perform(post("/api/v1/commerce/claims/50/escalate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk());

        // 3. 带 rebuttalNote 和 evidenceAssetIds
        buyerMvc.perform(post("/api/v1/commerce/claims/50/escalate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"rebuttalNote": "开箱视频截图为证", "evidenceAssetIds": [21, 22]}
                                """))
                .andExpect(status().isOk());
        verify(buyerService).escalate(BUYER_ID, 50L, "开箱视频截图为证", List.of(21L, 22L));

        // 4. 兼容 reason 字段
        buyerMvc.perform(post("/api/v1/commerce/claims/50/escalate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reason": "补充快递面单照", "evidenceAssetIds": [23]}
                                """))
                .andExpect(status().isOk());
        verify(buyerService).escalate(BUYER_ID, 50L, "补充快递面单照", List.of(23L));
    }

    @Test
    void merchantRejectAcceptsOptionalCounterEvidenceAssetIds() throws Exception {
        AfterSaleView view = sampleView(AfterSaleStatus.REJECTED);
        when(merchantService.reject(anyLong(), anyLong(), any(), any())).thenReturn(view);

        merchantMvc.perform(post("/api/v1/commerce/merchant/claims/50/reject")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"note": "发货前完好", "evidenceAssetIds": [31, 32]}
                                """))
                .andExpect(status().isOk());
        verify(merchantService).reject(SHOPKEEPER_ID, 50L, "发货前完好", List.of(31L, 32L));

        merchantMvc.perform(post("/api/v1/commerce/merchant/claims/50/reject")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"note": "超出退货范围"}
                                """))
                .andExpect(status().isOk());
        verify(merchantService).reject(SHOPKEEPER_ID, 50L, "超出退货范围", null);
    }

    private static AfterSaleView sampleView(AfterSaleStatus status) {
        return new AfterSaleView(50L, 100L, "202610010001", BUYER_ID, 11L, "测试店铺",
                AfterSaleType.RETURN_AND_REFUND, status, "盒损", null, null,
                null, null, null, null, null, null,
                PaymentMethod.BALANCE, new BigDecimal("79.80"), 0L, Instant.EPOCH, null);
    }

    private static HandlerMethodArgumentResolver principalResolver(long userId) {
        AuthenticatedUser principal = mock(AuthenticatedUser.class);
        when(principal.getId()).thenReturn(userId);
        when(principal.getUsername()).thenReturn("user_" + userId);
        return new HandlerMethodArgumentResolver() {
            @Override
            public boolean supportsParameter(MethodParameter parameter) {
                return parameter.hasParameterAnnotation(AuthenticationPrincipal.class);
            }

            @Override
            public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
                                          NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
                return principal;
            }
        };
    }
}
