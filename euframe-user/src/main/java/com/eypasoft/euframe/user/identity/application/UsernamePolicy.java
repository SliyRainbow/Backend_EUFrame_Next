package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import java.util.regex.Pattern;

/**
 * 用户名字符与长度校验策略，供注册与个人资料修改统一复用。
 *
 * <p>要求仅包含字母、数字、下划线或短横线，长度处于 {@code [clamp(configuredMinLength, 3, 20), 30]} 之间。</p>
 */
final class UsernamePolicy {

    static final int FLOOR_MIN_LENGTH = 3;
    static final int CEILING_MIN_LENGTH = 20;
    static final int MAX_LENGTH = 30;

    private static final Pattern USERNAME_CHARS = Pattern.compile("^[A-Za-z0-9_\\-]+$");

    private UsernamePolicy() { }

    static void requireAcceptable(String username, int configuredMinLength) {
        int minLength = Math.clamp(configuredMinLength, FLOOR_MIN_LENGTH, CEILING_MIN_LENGTH);
        if (username == null || username.length() < minLength || username.length() > MAX_LENGTH
                || !USERNAME_CHARS.matcher(username).matches()) {
            throw new BusinessException("用户名仅支持字母、数字、下划线、短横线，长度 " + minLength + "–" + MAX_LENGTH);
        }
    }
}
