package com.eypasoft.euframe.commerce.payment.application;

import com.eypasoft.euframe.commerce.payment.application.port.out.EpayClient;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider.EpaySettings;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 通道桩：查单与退款怎么回答由用例决定，并记下查过哪些单号、退过哪些流水。
 *
 * <p>没交代过的单号一律回答「未支付」——这也是通道对一笔从没被打开过的支付链接的真实回答
 * （{@code JdkEpayClient} 把「订单号不存在」认作未支付）。退款默认回答「退了」。</p>
 *
 * <p>公开给售后的测试共用：退款同样要调这个通道。</p>
 */
public final class FakeEpayClient implements EpayClient {

    public static final String TRADE_NO = "2026092122001400001";

    /** 收到的一次退款请求。 */
    public record RefundRequest(String tradeNo, BigDecimal money) { }

    private final List<RefundRequest> refundRequests = new CopyOnWriteArrayList<>();
    private volatile EpayRefundResult refundAnswer =
            new EpayRefundResult(RefundOutcome.SUCCEEDED, "退款成功", Map.of("msg", "退款成功", "code", 0));

    private final Map<String, EpayOrderQueryResult> answers = new ConcurrentHashMap<>();
    private volatile EpayOrderQueryResult fallback = new EpayOrderQueryResult(false, null, Map.of());
    private volatile boolean unreachable;
    private final List<String> queried = new CopyOnWriteArrayList<>();

    @Override
    public EpayOrderQueryResult queryOrder(EpaySettings settings, String payNo) {
        queried.add(payNo);
        if (unreachable) {
            throw new BusinessException(502, "commerce.payment.query_failed", "暂时无法确认支付状态，请稍后重试，请勿重复付款");
        }
        return answers.getOrDefault(payNo, fallback);
    }

    @Override
    public EpayRefundResult refund(EpaySettings settings, String tradeNo, BigDecimal money, String refundNo) {
        refundRequests.add(new RefundRequest(tradeNo, money));
        return refundAnswer;
    }

    /** 之后的退款请求都这样回答。 */
    public void answerRefunds(RefundOutcome outcome, String message) {
        refundAnswer = new EpayRefundResult(outcome, message, Map.of("msg", message));
    }

    public List<RefundRequest> refundRequests() {
        return List.copyOf(refundRequests);
    }

    /** 通道说这个单号已付。 */
    void paid(String payNo, String money) {
        answers.put(payNo, paidResult(money));
    }

    /** 通道对任何单号都说已付。 */
    void everythingPaid(String money) {
        fallback = paidResult(money);
    }

    /** 通道对任何单号都这样回答（金额不符、可空字段之类的特殊报文）。 */
    void answerEverything(EpayOrderQueryResult answer) {
        fallback = answer;
    }

    /** 通道查不到（超时、5xx、报文不认得）。 */
    void goesDown() {
        unreachable = true;
    }

    int queries() {
        return queried.size();
    }

    List<String> queried() {
        return List.copyOf(queried);
    }

    private static EpayOrderQueryResult paidResult(String money) {
        return new EpayOrderQueryResult(true, TRADE_NO, Map.of("status", 1, "trade_no", TRADE_NO, "money", money));
    }
}
