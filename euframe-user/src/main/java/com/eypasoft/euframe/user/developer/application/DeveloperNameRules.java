package com.eypasoft.euframe.user.developer.application;

import com.eypasoft.euframe.common.exception.BusinessException;

/**
 * 开发者资源名称（OAuth 应用名称、个人访问令牌名称等）规范化与长度校验规则。
 */
final class DeveloperNameRules {

    static final int MAX_LENGTH = 80;

    private DeveloperNameRules() { }

    static String normalize(String rawName, String errorCode, String label) {
        if (rawName == null || rawName.isBlank()) {
            throw new BusinessException(400, errorCode, label + "不能为空");
        }
        String trimmed = rawName.strip();
        if (trimmed.length() > MAX_LENGTH) {
            throw new BusinessException(400, errorCode, label + "不能超过 " + MAX_LENGTH + " 个字符");
        }
        return trimmed;
    }
}
