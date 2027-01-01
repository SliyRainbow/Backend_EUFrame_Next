package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.exception.BusinessException;

/**
 * 新密码复杂度与长度校验策略，供注册、找回密码、修改密码与首次建站初始化统一复用。
 *
 * <p>要求长度处于 {@code [effectiveMin, 64]} 之间，同时包含字母与数字，且不得与用户名相同。</p>
 */
public final class PasswordPolicy {

    static final int DEFAULT_MIN_LENGTH = 8;
    static final int FLOOR_MIN_LENGTH = 6;
    static final int CEILING_MIN_LENGTH = 32;
    static final int MAX_LENGTH = 64;

    private PasswordPolicy() { }

    public static void requireAcceptable(String password, String username) {
        requireAcceptable(password, username, DEFAULT_MIN_LENGTH);
    }

    public static void requireAcceptable(String password, String username, int configuredMinLength) {
        int minLength = configuredMinLength <= 0
                ? DEFAULT_MIN_LENGTH
                : Math.clamp(configuredMinLength, FLOOR_MIN_LENGTH, CEILING_MIN_LENGTH);
        if (password == null || password.length() < minLength) {
            throw new BusinessException("密码至少 " + minLength + " 位");
        }
        if (password.length() > MAX_LENGTH) {
            throw new BusinessException("密码长度不超过 " + MAX_LENGTH + " 位");
        }
        boolean hasLetter = false;
        boolean hasDigit = false;
        for (int i = 0; i < password.length(); i++) {
            char c = password.charAt(i);
            if (Character.isLetter(c)) hasLetter = true;
            else if (Character.isDigit(c)) hasDigit = true;
        }
        if (!hasLetter || !hasDigit) {
            throw new BusinessException("密码必须同时包含字母和数字");
        }
        if (username != null && password.equalsIgnoreCase(username)) {
            throw new BusinessException("密码不能与用户名相同");
        }
    }
}
