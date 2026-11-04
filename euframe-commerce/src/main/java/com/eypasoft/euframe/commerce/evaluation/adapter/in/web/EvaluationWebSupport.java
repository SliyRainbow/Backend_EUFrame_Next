package com.eypasoft.euframe.commerce.evaluation.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.security.AuthenticatedUser;

import java.util.Locale;

/** 评价各控制器共用的小工具：取登录者、解析筛选参数。 */
final class EvaluationWebSupport {

    private EvaluationWebSupport() {
    }

    static long requireLogin(AuthenticatedUser user) {
        if (user == null || user.getId() == null) {
            throw new BusinessException(401, "commerce.evaluation.login_required", "请先登录");
        }
        return user.getId();
    }

    /** 查询参数按小写传（with_images），枚举是大写：统一在这里转换，非法值是 400 而不是 500。 */
    static <E extends Enum<E>> E parseFilter(Class<E> type, String raw) {
        try {
            return Enum.valueOf(type, raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException invalid) {
            throw new BusinessException(400, "commerce.evaluation.invalid_filter", "筛选条件无效");
        }
    }
}
