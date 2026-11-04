package com.eypasoft.euframe.commerce.payment.adapter.out;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider.EpaySettings;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JdkEpayClientTest {
    private HttpServer gateway;
    private EpaySettings settings;
    private int httpStatus = 200;
    private String response = "";
    private final JdkEpayClient client = new JdkEpayClient();

    @BeforeEach
    void startGateway() throws Exception {
        gateway = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        gateway.createContext("/api.php", exchange -> {
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
            exchange.sendResponseHeaders(httpStatus, bytes.length);
            try (var out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        gateway.start();
        settings = new EpaySettings(true, "http://127.0.0.1:" + gateway.getAddress().getPort(),
                "1000", "test-key");
    }

    @AfterEach
    void stopGateway() {
        gateway.stop(0);
    }

    @Test
    void paidResponseWithNullOptionalFieldsRemainsPaid() {
        // Real V1 response shape: optional fields can be JSON null.
        response = """
                {"code":1,"msg":"succ","pid":"1000","out_trade_no":"P1",
                 "trade_no":"T1","money":"0.10","status":"1","param":null,"payurl":null}
                """;

        var result = client.queryOrder(settings, "P1");

        assertThat(result.paid()).isTrue();
        assertThat(result.tradeNo()).isEqualTo("T1");
        assertThat(result.raw()).containsEntry("param", null).containsEntry("payurl", null);
        assertThatThrownBy(() -> result.raw().put("status", "0"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void unpaidResponseIsDistinctFromQueryFailure() {
        response = """
                {"code":1,"pid":1000,"out_trade_no":"P1","status":0,"trade_no":null,"endtime":null}
                """;
        assertThat(client.queryOrder(settings, "P1").paid()).isFalse();
    }

    @Test
    void businessFailureMustNotMasqueradeAsUnpaid() {
        response = """
                {"code":-2,"msg":"merchant key rejected"}
                """;
        assertQueryFailed();
    }

    @Test
    void malformedResponseMustNotMasqueradeAsUnpaid() {
        response = "<html>upstream error</html>";
        assertQueryFailed();
    }

    @Test
    void anOrderTheGatewayHasNeverSeenIsUnpaid() {
        // 支付链接发出去了却从没被打开：通道上没有这笔单，钱不可能已经到账。
        // 当成查询失败的话，这样的订单买家取消不了，也开不了新的支付链接
        response = """
                {"code":-1,"msg":"订单号不存在"}
                """;

        var result = client.queryOrder(settings, "P1");

        assertThat(result.paid()).isFalse();
        assertThat(result.tradeNo()).isNull();
    }

    @Test
    void otherGatewayErrorsAreStillQueryFailures() {
        // 「商户不存在」不是「这笔单不存在」：认不出的错误一律不能当成没付
        response = """
                {"code":-1,"msg":"商户不存在"}
                """;
        assertQueryFailed();
    }

    @Test
    void httpFailureMustNotMasqueradeAsUnpaid() {
        httpStatus = 503;
        response = "unavailable";
        assertQueryFailed();
    }

    @Test
    void responseForAnotherPaymentIsRejected() {
        response = """
                {"code":1,"pid":"1000","out_trade_no":"OTHER","status":1,"trade_no":"T1"}
                """;
        assertQueryFailed();
    }

    @Test
    void responseForAnotherMerchantIsRejected() {
        response = """
                {"code":1,"pid":"9999","out_trade_no":"P1","status":1,"trade_no":"T1"}
                """;
        assertQueryFailed();
    }

    private void assertQueryFailed() {
        assertThatThrownBy(() -> client.queryOrder(settings, "P1"))
                .isInstanceOf(BusinessException.class)
                .satisfies(error -> assertThat(((BusinessException) error).getMessageKey())
                        .isEqualTo("commerce.payment.query_failed"));
    }
}
