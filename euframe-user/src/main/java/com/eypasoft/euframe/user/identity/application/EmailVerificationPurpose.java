package com.eypasoft.euframe.user.identity.application;

/** 验证码用来做什么；一个用途的码不能拿去另一个用途用（摘要里混入了用途）。 */
public enum EmailVerificationPurpose {
    /** 注册前验证邮箱，此时还没有账号 */
    REGISTER,
    /** 忘了密码，用绑定的邮箱重设 */
    RESET_PASSWORD,
    /** 把账号的邮箱换成新地址，码发到新地址 */
    CHANGE_EMAIL
}
