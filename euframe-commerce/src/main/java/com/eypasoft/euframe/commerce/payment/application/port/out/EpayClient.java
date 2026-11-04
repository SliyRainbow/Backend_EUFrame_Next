package com.eypasoft.euframe.commerce.payment.application.port.out;

import com.eypasoft.euframe.common.service.RuntimeSettingsProvider.EpaySettings;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 易支付网关的出站端口。
 *
 * <p>签名里出现 {@link EpaySettings}（core 的运行时配置 record）而不是拆开的
 * gateway/pid/key 三件套：调用方每次要的都是一整套，拆开只是让三个参数
 * 在每个调用点重新结伴。</p>
 */
public interface EpayClient {

    /**
     * 主动查单。
     *
     * <p>只有渠道明确返回 status=0，或明确说没有这笔单（支付链接从没被打开过），才是未支付。
     * 网络、协议或其它渠道错误必须抛出异常，调用方提示「无法确认，请重试」，不能把查询失败伪装成未支付。</p>
     */
    EpayOrderQueryResult queryOrder(EpaySettings settings, String payNo);

    /**
     * 退款：按渠道流水号把这笔钱原路退回（{@code api.php?act=refund}，POST，成功码是 0）。
     *
     * <p>协议里没有我们的退款单号，同一笔钱请求两次，通道未必拦得住。所以调用方必须在调用之前
     * 先记下一笔「退款处理中」，结果不明（{@link RefundOutcome#UNKNOWN}）的绝不能自动重试，
     * 要人工到通道后台核对。商户后台没开「订单退款 API」时通道会明确拒绝（{@link RefundOutcome#REJECTED}）。</p>
     *
     * <p>不抛异常：网络、协议错误一律是 UNKNOWN——调用方要的是一个可以落库的结论，而不是一个异常。</p>
     */
    EpayRefundResult refund(EpaySettings settings, String tradeNo, BigDecimal money);

    /** 退款请求的结论。 */
    enum RefundOutcome {
        /** 通道说退了。 */
        SUCCEEDED,
        /** 通道明确拒绝（没开退款 API、余额不足、单号不对……），钱没动；可以修好再退。 */
        REJECTED,
        /** 不知道退没退：超时、5xx、报文认不出。只能人工核对。 */
        UNKNOWN
    }

    /**
     * @param message 通道给的说明（REJECTED 时是拒绝原因），或我们对 UNKNOWN 的说明；不含密钥
     * @param raw     原始报文，供对账；拿不到时为空
     */
    record EpayRefundResult(RefundOutcome outcome, String message, Map<String, Object> raw) {
        public EpayRefundResult {
            raw = raw == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(raw));
        }
    }

    /**
     * 查单结果。
     *
     * @param paid    渠道侧已支付（status=1）
     * @param tradeNo 渠道流水号；未支付时为 null
     * @param raw     原始报文，供对账复盘
     */
    record EpayOrderQueryResult(boolean paid, String tradeNo, Map<String, Object> raw) {
        public EpayOrderQueryResult {
            // V1 的 param/payurl 等可选字段可以为 JSON null，必须原样保留凭证。
            raw = raw == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(raw));
        }
    }
}
