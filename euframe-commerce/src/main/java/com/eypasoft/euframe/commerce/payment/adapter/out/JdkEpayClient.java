package com.eypasoft.euframe.commerce.payment.adapter.out;

import com.eypasoft.euframe.commerce.payment.application.port.out.EpayClient;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider.EpaySettings;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * 易支付网关的 JDK HttpClient 实现。不引新依赖：查单就是一次 GET + JSON 解析。
 *
 * <p>安全注意：查单 URL 里带商户密钥（协议如此），所以本类绝不打印 URL 全文——
 * 日志只记 payNo 与结果，密钥不出现在任何日志里。</p>
 */
@Component
public class JdkEpayClient implements EpayClient {

    private static final Logger log = LoggerFactory.getLogger(JdkEpayClient.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    /**
     * 通道说「没有这笔单」的报文。协议只规定 code≠1 即失败，不区分「单不存在」与其它错误；
     * 彩虹易支付及其衍生版回的是「订单号不存在」。
     */
    private static final Pattern UNKNOWN_ORDER =
            Pattern.compile("订单号?不存在|order (?:does not exist|not found)", Pattern.CASE_INSENSITIVE);

    // 不跟随跳转：查单地址里带着商户密钥，被 30x 引去别处就等于把密钥交给了别人。
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(TIMEOUT)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    private final ObjectMapper mapper = new ObjectMapper()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    @Override
    public EpayOrderQueryResult queryOrder(EpaySettings settings, String payNo) {
        log.info("epay query started payNo={}", payNo);
        try {
            // 密钥只进 URL（协议要求），不进日志
            String url = settings.endpoint("api.php") + "?act=order&pid=" + urlEncode(settings.pid())
                    + "&key=" + urlEncode(settings.key()) + "&out_trade_no=" + urlEncode(payNo);
            HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(TIMEOUT).GET().build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                log.warn("epay query rejected payNo={} httpStatus={}", payNo, response.statusCode());
                throw queryFailed();
            }
            Map<String, Object> body = mapper.readValue(response.body(), new TypeReference<>() { });
            if (body == null) {
                log.warn("epay query rejected payNo={} reason=empty_response", payNo);
                throw queryFailed();
            }
            if (!"1".equals(String.valueOf(body.get("code")))) {
                if (reportsUnknownOrder(body)) {
                    // 通道上没有这笔单：支付链接发出去了却从没被打开（或通道拒收了下单），钱不可能已经到账
                    log.info("epay query completed payNo={} paid=false reason=unknown_order", payNo);
                    return new EpayOrderQueryResult(false, null, body);
                }
                log.warn("epay query rejected payNo={} reason=gateway_error", payNo);
                throw queryFailed();
            }
            String status = Objects.toString(body.get("status"), "");
            String tradeNo = Objects.toString(body.get("trade_no"), "");
            if (!settings.pid().equals(Objects.toString(body.get("pid"), ""))
                    || !payNo.equals(body.get("out_trade_no"))
                    || !("0".equals(status) || "1".equals(status))
                    || ("1".equals(status) && tradeNo.isBlank())) {
                log.warn("epay query rejected payNo={} reason=invalid_payment_response", payNo);
                throw queryFailed();
            }
            log.info("epay query completed payNo={} paid={}", payNo, "1".equals(status));
            return new EpayOrderQueryResult("1".equals(status), tradeNo.isBlank() ? null : tradeNo, body);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            log.warn("epay query failed payNo={} reason=interrupted", payNo);
            throw queryFailed();
        } catch (IOException | IllegalArgumentException failure) {
            // 异常消息可能含带 key 的请求 URL；只记类型，不打印消息或原始报文。
            log.warn("epay query failed payNo={} reason={}", payNo, failure.getClass().getSimpleName());
            throw queryFailed();
        }
    }

    /**
     * 认得出的「单不存在」才当未付；认不出的错误一律当查询失败——把真正的故障当成「没付」，
     * 会在钱可能已经到账的时候关单。
     */
    static boolean reportsUnknownOrder(Map<String, Object> body) {
        return UNKNOWN_ORDER.matcher(Objects.toString(body.get("msg"), "")).find();
    }

    @Override
    public EpayRefundResult refund(EpaySettings settings, String tradeNo, BigDecimal money) {
        log.info("epay refund started tradeNo={} money={}", tradeNo, money.toPlainString());
        // 密钥放进表单正文而不是地址：地址会进访问日志
        String form = "pid=" + urlEncode(settings.pid()) + "&key=" + urlEncode(settings.key())
                + "&trade_no=" + urlEncode(tradeNo) + "&money=" + urlEncode(money.toPlainString());
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(settings.endpoint("api.php") + "?act=refund"))
                    .timeout(TIMEOUT)
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form))
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                log.warn("epay refund unknown tradeNo={} httpStatus={}", tradeNo, response.statusCode());
                return new EpayRefundResult(RefundOutcome.UNKNOWN, "通道返回 HTTP " + response.statusCode(), null);
            }
            Map<String, Object> body = mapper.readValue(response.body(), new TypeReference<>() { });
            if (body == null || !body.containsKey("code")) {
                log.warn("epay refund unknown tradeNo={} reason=unrecognized_response", tradeNo);
                return new EpayRefundResult(RefundOutcome.UNKNOWN, "通道返回的报文认不出", body);
            }
            String message = Objects.toString(body.get("msg"), "");
            if ("0".equals(String.valueOf(body.get("code")))) {
                log.info("epay refund completed tradeNo={}", tradeNo);
                return new EpayRefundResult(RefundOutcome.SUCCEEDED, message, body);
            }
            log.warn("epay refund rejected tradeNo={} code={}", tradeNo, body.get("code"));
            return new EpayRefundResult(RefundOutcome.REJECTED, message.isBlank() ? "通道拒绝退款" : message, body);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            log.warn("epay refund unknown tradeNo={} reason=interrupted", tradeNo);
            return new EpayRefundResult(RefundOutcome.UNKNOWN, "请求被中断", null);
        } catch (IOException | IllegalArgumentException failure) {
            // 异常消息可能含请求地址；只记类型
            log.warn("epay refund unknown tradeNo={} reason={}", tradeNo, failure.getClass().getSimpleName());
            return new EpayRefundResult(RefundOutcome.UNKNOWN, "无法确认通道是否已退款", null);
        }
    }

    private static BusinessException queryFailed() {
        return new BusinessException(502, "commerce.payment.query_failed", "暂时无法确认支付状态，请稍后重试，请勿重复付款");
    }

    private static String urlEncode(String value) {
        return java.net.URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8);
    }
}
