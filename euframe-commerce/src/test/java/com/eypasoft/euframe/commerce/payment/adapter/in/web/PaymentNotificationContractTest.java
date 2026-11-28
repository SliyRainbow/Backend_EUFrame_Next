package com.eypasoft.euframe.commerce.payment.adapter.in.web;

import com.eypasoft.euframe.commerce.payment.application.PaymentService;
import com.eypasoft.euframe.commerce.payment.application.WalletRechargeService;
import com.eypasoft.euframe.commerce.shared.adapter.in.web.CommerceRateGuard;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Map;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PaymentNotificationContractTest {
    @Test
    void duplicateSignedFieldsAreRejectedBeforeSettlement() throws Exception {
        var payments = mock(PaymentService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new PaymentController(payments, mock(WalletRechargeService.class), mock(CommerceRateGuard.class))).build();
        mvc.perform(get("/api/commerce/payments/epay/notify").param("out_trade_no", "one", "two"))
                .andExpect(status().isOk()).andExpect(content().string("fail")).andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(post("/api/commerce/payments/epay/notify").param("sign", "one", "two"))
                .andExpect(status().isOk()).andExpect(content().string("fail"));
        verifyNoInteractions(payments);
    }

    @Test
    void oversizedParametersAreRejectedWithoutInvokingPaymentLogic() throws Exception {
        var payments = mock(PaymentService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new PaymentController(payments, mock(WalletRechargeService.class),
                mock(CommerceRateGuard.class))).build();
        mvc.perform(get("/api/commerce/payments/epay/notify").param("sign", "x".repeat(2049)))
                .andExpect(status().isOk()).andExpect(content().string("fail"));
        var request = post("/api/commerce/payments/epay/notify");
        for (int index = 0; index < 33; index++) request.param("field" + index, "value");
        mvc.perform(request).andExpect(status().isOk()).andExpect(content().string("fail"));
        verifyNoInteractions(payments);
    }

    @Test
    void acceptedProviderNotificationsRetainTheirLiteralAcknowledgement() throws Exception {
        var payments = mock(PaymentService.class);
        var params = Map.of("out_trade_no", "example", "trade_no", "provider");
        when(payments.handleNotify(params)).thenReturn("success");
        var mvc = MockMvcBuilders.standaloneSetup(new PaymentController(payments, mock(WalletRechargeService.class), mock(CommerceRateGuard.class))).build();
        mvc.perform(post("/api/commerce/payments/epay/notify").param("out_trade_no", "example").param("trade_no", "provider"))
                .andExpect(status().isOk()).andExpect(content().string("success")).andExpect(content().contentTypeCompatibleWith("text/plain"));
        verify(payments).handleNotify(params);
    }
}
