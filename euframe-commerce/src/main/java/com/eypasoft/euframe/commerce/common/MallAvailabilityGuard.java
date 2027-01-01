package com.eypasoft.euframe.commerce.common;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;

/**
 * 商城总开关校验。
 *
 * <p>{@code mall_policy.mallEnabled} 关闭时整个店面及相关写入口统一返回 403，
 * 避免仅隐藏前端入口而被直接调用接口绕过。</p>
 */
public final class MallAvailabilityGuard {

    private MallAvailabilityGuard() {
    }

    /** 校验商城处于开放状态，否则抛出 403 {@code commerce.mall_disabled}。 */
    public static void requireEnabled(RuntimeSettingsProvider runtimeSettings) {
        RuntimeSettingsProvider effective = runtimeSettings == null ? RuntimeSettingsProvider.DEFAULTS : runtimeSettings;
        if (!effective.mallEnabled()) {
            throw new BusinessException(403, "commerce.mall_disabled", "商城暂未开放");
        }
    }
}
