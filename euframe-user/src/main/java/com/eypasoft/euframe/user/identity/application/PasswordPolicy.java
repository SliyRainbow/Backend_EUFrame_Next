package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.exception.BusinessException;

/**
 * 新密码的强度：8–64 位、同时有字母和数字、不等于用户名。注册、找回密码、修改密码共用这一套。
 * 规则故意宽松（避免误伤老用户），但挡得住空串、纯数字、密码同用户名这些最常见的弱密码；
 * 前端表单也校验一遍，这里是服务端防绕过。
 */
final class PasswordPolicy {

    static final int MIN_LENGTH = 8;
    static final int MAX_LENGTH = 64;

    private PasswordPolicy() { }

    static void requireAcceptable(String password, String username) {
        if (password == null || password.length() < MIN_LENGTH) {
            throw new BusinessException("密码至少 " + MIN_LENGTH + " 位");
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
