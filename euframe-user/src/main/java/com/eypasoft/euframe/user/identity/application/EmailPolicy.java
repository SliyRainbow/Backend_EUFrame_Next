package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import java.util.regex.Pattern;

/**
 * 邮箱格式与长度校验策略，供注册与更换邮箱统一复用。
 *
 * <p>要求长度不超过 100 个字符且符合基础邮箱格式。</p>
 */
final class EmailPolicy {

    static final int MAX_LENGTH = 100;

    private static final Pattern EMAIL = Pattern.compile("^[\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)+$");

    private EmailPolicy() { }

    static void requireAcceptable(String email) {
        if (email == null || email.length() > MAX_LENGTH || !EMAIL.matcher(email).matches()) {
            throw new BusinessException("邮箱格式不正确");
        }
    }
}
