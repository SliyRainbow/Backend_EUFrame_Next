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
        return requireText(value, maxLength, key, message, key, message + "（最多 " + maxLength + " 字）");
    }

    /**
     * 校验必填文本：去除首尾空白，拒绝空串及超出最大长度的输入，并分别指定缺失与超长的错误键和提示。
     */
    public static String requireText(String value, int maxLength,
                                     String blankKey, String blankMessage,
                                     String tooLongKey, String tooLongMessage) {
        String trimmed = value == null ? "" : value.strip();
        if (trimmed.isEmpty()) {
            throw new BusinessException(400, blankKey, blankMessage);
        }
        if (trimmed.length() > maxLength) {
            throw new BusinessException(400, tooLongKey, tooLongMessage);
        }
        return trimmed;
    }

    /**
     * 校验可选文本：null 或纯空白归一为 null，非空时去除首尾空白并拒绝超出最大长度的输入。
     */
    public static String optionalText(String value, int maxLength, String tooLongKey, String tooLongMessage) {
        if (value == null) return null;
        String trimmed = value.strip();
        if (trimmed.isEmpty()) return null;
        if (trimmed.length() > maxLength) {
            throw new BusinessException(400, tooLongKey, tooLongMessage);
        }
        return trimmed;
    }
}
