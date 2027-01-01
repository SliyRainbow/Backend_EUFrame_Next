package com.eypasoft.euframe.commerce.common;

import com.eypasoft.euframe.common.exception.BusinessException;

/**
 * 商城领域文本校验规则。
 */
public final class CommerceTextRules {

    private CommerceTextRules() {
    }

    /**
     * 校验必填文本：去除首尾空白，拒绝空串及超出最大长度的输入。
     */
    public static String requireText(String value, int maxLength, String key, String message) {
        String trimmed = value == null ? "" : value.strip();
        if (trimmed.isEmpty()) {
            throw new BusinessException(400, key, message);
        }
        if (trimmed.length() > maxLength) {
            throw new BusinessException(400, key, message + "（最多 " + maxLength + " 字）");
        }
        return trimmed;
    }
}
