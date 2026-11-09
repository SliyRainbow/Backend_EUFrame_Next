package com.eypasoft.euframe.user.accesspass.domain;

import com.eypasoft.euframe.common.exception.BusinessException;

/** 这一档为什么不能买。用户中心据此把按钮置灰并写明原因；硬要买时就是对应的错误。 */
public enum UnavailableReason {

    PLAN_RETIRED(409, "content_pass.plan_retired", "该套餐已停止销售，请选择高级通行证或临时高级通行证"),
    ALREADY_PERMANENT(409, "content_pass.already_permanent", "你已永久拥有高级通行证"),
    HIGHER_RATING_HELD(409, "content_pass.higher_rating_held", "你持有更高分级的通行证，买这一档只会降级"),
    PERMANENT_LOWER_HELD(409, "content_pass.permanent_lower_held", "你持有永久的通行证，升级请选择永久套餐，否则到期后连原来的分级也没有了"),
    RENEWAL_LIMIT(409, "content_pass.renewal_limit", "有效期最多攒到十年，等用掉一些再续"),
    UNDER_AGE(403, "content_pass.under_age", "根据你资料里的生日，你还未满 18 周岁，不能购买这一档通行证");

    private final int status;
    private final String messageKey;
    private final String message;

    UnavailableReason(int status, String messageKey, String message) {
        this.status = status;
        this.messageKey = messageKey;
        this.message = message;
    }

    public BusinessException toException() {
        return new BusinessException(status, messageKey, message);
    }
}
