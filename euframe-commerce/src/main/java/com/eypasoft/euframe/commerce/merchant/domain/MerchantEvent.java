package com.eypasoft.euframe.commerce.merchant.domain;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.time.Instant;
import java.util.Objects;

/**
 * 平台对店铺的一次处置：谁、什么时候、为什么，把什么从什么改成了什么。只追加，不修改。
 *
 * <p>店铺表只存「现在」；店主申诉、抽成争议、事后复盘都要凭这条记录。</p>
 *
 * @param fromValue 处置前的值：状态类动作是状态名，调整分级是分级代码
 * @param reason    暂停与关店必填（店主看得到，也是申诉的依据）；其余可空
 * @param createdAt 未落库时为 null，由数据库记下处置时刻
 */
public record MerchantEvent(Long id, long merchantId, Action action, String fromValue, String toValue,
                            long actorUserId, String reason, Instant createdAt) {

    public static final int REASON_MAX_LENGTH = 500;

    public MerchantEvent {
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(fromValue, "fromValue");
        Objects.requireNonNull(toValue, "toValue");
        reason = reason == null || reason.isBlank() ? null : reason.strip();
        if (reason != null && reason.length() > REASON_MAX_LENGTH) {
            throw new BusinessException(400, "commerce.merchant.reason_too_long",
                    "处置原因最多 " + REASON_MAX_LENGTH + " 字");
        }
        if (reason == null && action.requiresReason()) {
            throw new BusinessException(400, "commerce.merchant.reason_required", "暂停或关闭店铺必须写明原因");
        }
    }

    /** 一次新的处置，落库时由数据库记下时刻。 */
    public static MerchantEvent of(long merchantId, Action action, String fromValue, String toValue,
                                   long actorUserId, String reason) {
        return new MerchantEvent(null, merchantId, action, fromValue, toValue, actorUserId, reason, null);
    }

    /** 处置动作。取值与 {@code ck_merchant_event_action} 一一对应。 */
    public enum Action {
        SUSPEND, REACTIVATE, CLOSE, CHANGE_TIER;

        boolean requiresReason() {
            return this == SUSPEND || this == CLOSE;
        }
    }
}
