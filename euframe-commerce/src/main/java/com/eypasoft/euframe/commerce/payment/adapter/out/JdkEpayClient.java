package com.eypasoft.euframe.commerce.payment.adapter.out;

import com.eypasoft.euframe.commerce.payment.application.port.out.EpayClient;
import com.eypasoft.euframe.commerce.payment.domain.EpaySigner;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider.EpaySettings;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;

/** Epay V2 form POST adapter. Every response is bounded and verified before business fields are used. */
@Component
public class JdkEpayClient implements EpayClient {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final int MAX_RESPONSE_BYTES = 64 * 1024;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).followRedirects(HttpClient.Redirect.NEVER).build();
    private final ObjectMapper mapper = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .build();

    @Override
    public EpayOrderQueryResult queryOrder(EpaySettings settings, String payNo) {
        try {
            Map<String, Object> body = post(settings, "api/pay/query", Map.of("out_trade_no", payNo));
            // The provider documents no stable "unknown order" error code. An error is never treated as unpaid.
            if (!"0".equals(text(body, "code")) || !settings.pid().equals(text(body, "pid"))
                    || !payNo.equals(text(body, "out_trade_no"))) throw queryFailed();
            String status = text(body, "status");
            String trade = text(body, "trade_no");
            if (!List.of("0", "1").contains(status) || ("1".equals(status) && trade.isBlank())) throw queryFailed();
            return new EpayOrderQueryResult("1".equals(status), trade.isBlank() ? null : trade, body);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw queryFailed();
        } catch (IOException | JacksonException | IllegalArgumentException invalid) {
            throw queryFailed();
        }
    }

    @Override
    public EpayRefundResult refund(EpaySettings settings, String tradeNo, BigDecimal money, String refundNo) {
        try {
            Map<String, Object> body = post(settings, "api/pay/refund", Map.of(
                    "trade_no", tradeNo, "money", money.toPlainString(), "out_refund_no", refundNo));
            var code = text(body, "code");
            if (!code.matches("0|-?[1-9][0-9]{0,9}")) return unknownRefund();
            if (!"0".equals(code)) {
                return new EpayRefundResult(RefundOutcome.REJECTED, "支付平台拒绝退款，请核对渠道记录", body);
            }
            if (!tradeNo.equals(text(body, "trade_no")) || !refundNo.equals(text(body, "out_refund_no"))
                    || new BigDecimal(text(body, "money")).compareTo(money) != 0 || text(body, "refund_no").isBlank()) {
                return new EpayRefundResult(RefundOutcome.UNKNOWN, "退款响应与申请不一致，请核对渠道记录", body);
            }
            return new EpayRefundResult(RefundOutcome.SUCCEEDED, "退款成功", body);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return unknownRefund();
        } catch (IOException | IllegalArgumentException invalid) {
            return unknownRefund();
        }
    }

    private Map<String, Object> post(EpaySettings settings, String path, Map<String, String> fields)
            throws IOException, InterruptedException {
        if (!settings.configured()) throw new IllegalArgumentException("Epay V2 is not configured");
        Map<String, String> params = new LinkedHashMap<>(fields);
        params.put("pid", settings.pid());
        params.put("timestamp", Long.toString(Instant.now().getEpochSecond()));
        params.put("sign_type", "RSA");
        params.put("sign", EpaySigner.sign(params, settings.merchantPrivateKey()));
        String form = params.entrySet().stream().map(entry -> encode(entry.getKey()) + "=" + encode(entry.getValue()))
                .collect(java.util.stream.Collectors.joining("&"));
        HttpRequest request = HttpRequest.newBuilder(URI.create(settings.endpoint(path))).timeout(TIMEOUT)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form, StandardCharsets.UTF_8)).build();
        var response = http.send(request, ignored -> new BoundedBody());
        if (response.statusCode() != 200) throw new IOException("Unsuccessful payment HTTP response");
        Map<String, Object> body = mapper.readValue(response.body(), new TypeReference<>() { });
        if (body == null) throw new IOException("Missing payment response");
        Map<String, String> signed = new LinkedHashMap<>();
        for (var entry : body.entrySet()) {
            if (entry.getValue() instanceof Map<?, ?> || entry.getValue() instanceof List<?>) continue;
            signed.put(entry.getKey(), entry.getValue() == null ? null : entry.getValue().toString());
        }
        if (!EpaySigner.verifyMessage(signed, settings.platformPublicKey())) throw new IOException("Invalid payment response signature");
        return body;
    }

    private static final class BoundedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> delegate = HttpResponse.BodySubscribers.ofByteArray();
        private Flow.Subscription subscription;
        private long bytes;
        @Override public CompletionStage<byte[]> getBody() { return delegate.getBody(); }
        @Override public void onSubscribe(Flow.Subscription next) {
            subscription = next;
            delegate.onSubscribe(next);
        }
        @Override public void onNext(List<ByteBuffer> chunks) {
            bytes += chunks.stream().mapToLong(ByteBuffer::remaining).sum();
            if (bytes > MAX_RESPONSE_BYTES) {
                subscription.cancel();
                delegate.onError(new IOException("Payment response exceeds limit"));
            } else delegate.onNext(chunks);
        }
        @Override public void onError(Throwable error) { delegate.onError(error); }
        @Override public void onComplete() { delegate.onComplete(); }
    }

    private static String text(Map<String, Object> body, String field) { return Objects.toString(body.get(field), ""); }
    private static String encode(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
    private static EpayRefundResult unknownRefund() { return new EpayRefundResult(RefundOutcome.UNKNOWN, "无法确认通道是否已退款，请核对渠道记录", null); }
    private static BusinessException queryFailed() {
        return new BusinessException(502, "commerce.payment.query_failed", "暂时无法确认支付状态，请稍后重试，请勿重复付款");
    }
}
