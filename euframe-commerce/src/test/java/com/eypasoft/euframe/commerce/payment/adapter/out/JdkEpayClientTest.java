package com.eypasoft.euframe.commerce.payment.adapter.out;

import com.eypasoft.euframe.commerce.payment.domain.EpaySigner;
import com.eypasoft.euframe.commerce.payment.application.port.out.EpayClient.RefundOutcome;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider.EpaySettings;
import com.eypasoft.euframe.testsupport.PaymentTestKeys;
import tools.jackson.databind.json.JsonMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JdkEpayClientTest {
    private HttpServer server;
    private EpaySettings settings;
    private final JdkEpayClient client = new JdkEpayClient();
    private Map<String, String> response;
    private Map<String, String> received;
    private String receivedMethod;
    private String receivedPath;
    private boolean sign = true;
    private String rawResponse;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            receivedMethod = exchange.getRequestMethod();
            receivedPath = exchange.getRequestURI().getPath();
            received = new LinkedHashMap<>();
            for (String field : new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8).split("&")) {
                String[] parts = field.split("=", 2);
                received.put(URLDecoder.decode(parts[0], StandardCharsets.UTF_8),
                        parts.length == 2 ? URLDecoder.decode(parts[1], StandardCharsets.UTF_8) : "");
            }
            Map<String, String> values = new LinkedHashMap<>(response);
            values.putIfAbsent("timestamp", Long.toString(Instant.now().getEpochSecond()));
            values.put("sign_type", "RSA");
            if (sign) values.put("sign", EpaySigner.sign(values, PaymentTestKeys.PLATFORM_PRIVATE));
            byte[] body = rawResponse == null ? JsonMapper.builder().build().writeValueAsBytes(values) : rawResponse.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (var out = exchange.getResponseBody()) { out.write(body); }
        });
        server.start();
        settings = new EpaySettings(true, "http://127.0.0.1:" + server.getAddress().getPort(), "1000",
                PaymentTestKeys.MERCHANT_PRIVATE, PaymentTestKeys.PLATFORM_PUBLIC, true, true);
        response = new LinkedHashMap<>(Map.of("code", "0", "pid", "1000", "out_trade_no", "P1",
                "trade_no", "T1", "money", "1.00", "status", "1"));
    }

    @AfterEach void stop() { server.stop(0); }

    @Test
    void signedPostQueryReturnsOnlyVerifiedMerchantAndOrderEvidence() {
        assertThat(client.queryOrder(settings, "P1").paid()).isTrue();
        assertThat(receivedMethod).isEqualTo("POST");
        assertThat(receivedPath).isEqualTo("/api/pay/query");
        assertThat(EpaySigner.verifyMessage(received, PaymentTestKeys.MERCHANT_PUBLIC)).isTrue();
        assertThat(received).doesNotContainKeys("key", "merchantPrivateKey", "platformPublicKey");
    }

    @Test
    void onlyAnExplicitVerifiedUnpaidStatusMeansUnpaid() {
        response.put("status", "0");
        assertThat(client.queryOrder(settings, "P1").paid()).isFalse();
        response.put("code", "-1");
        response.put("msg", "订单不存在");
        assertQueryFailed();
    }

    @Test
    void invalidSignaturesStaleResponsesWrongMerchantAndWrongOrderNeverSettle() {
        sign = false;
        assertQueryFailed();
        sign = true;
        response.put("timestamp", "1600000000");
        assertQueryFailed();
        response.remove("timestamp");
        response.put("pid", "1001");
        assertQueryFailed();
        response.put("pid", "1000");
        response.put("out_trade_no", "P2");
        assertQueryFailed();
        response.put("out_trade_no", "P1");
        response.put("status", "2");
        assertQueryFailed();
    }

    @Test
    void duplicateFieldsAndOversizedBodiesAreRejected() {
        rawResponse = "{\"code\":0,\"code\":1}";
        assertQueryFailed();
        rawResponse = "x".repeat(65537);
        assertQueryFailed();
    }

    @Test
    void refundsUseThePersistedRefundNumberAndCheckTheReturnedAmount() {
        response = new LinkedHashMap<>(Map.of("code", "0", "trade_no", "T1", "refund_no", "R1",
                "out_refund_no", "RF1", "money", "1.00"));
        assertThat(client.refund(settings, "T1", new BigDecimal("1.00"), "RF1").outcome()).isEqualTo(RefundOutcome.SUCCEEDED);
        assertThat(receivedPath).isEqualTo("/api/pay/refund");
        assertThat(received).containsEntry("out_refund_no", "RF1");
        assertThat(EpaySigner.verifyMessage(received, PaymentTestKeys.MERCHANT_PUBLIC)).isTrue();
        response.put("money", "2.00");
        assertThat(client.refund(settings, "T1", new BigDecimal("1.00"), "RF1").outcome()).isEqualTo(RefundOutcome.UNKNOWN);
        response.remove("code");
        assertThat(client.refund(settings, "T1", new BigDecimal("1.00"), "RF1").outcome()).isEqualTo(RefundOutcome.UNKNOWN);
        response.put("code", "invalid");
        assertThat(client.refund(settings, "T1", new BigDecimal("1.00"), "RF1").outcome()).isEqualTo(RefundOutcome.UNKNOWN);
        response.put("code", "-1");
        assertThat(client.refund(settings, "T1", new BigDecimal("1.00"), "RF1").outcome()).isEqualTo(RefundOutcome.REJECTED);
        sign = false;
        assertThat(client.refund(settings, "T1", new BigDecimal("1.00"), "RF1").outcome()).isEqualTo(RefundOutcome.UNKNOWN);
    }

    private void assertQueryFailed() {
        assertThatThrownBy(() -> client.queryOrder(settings, "P1")).isInstanceOf(BusinessException.class);
    }
}
