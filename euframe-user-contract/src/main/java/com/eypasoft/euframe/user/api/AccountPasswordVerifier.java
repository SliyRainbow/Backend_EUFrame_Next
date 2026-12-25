package com.eypasoft.euframe.user.api;

/**
 * 高敏业务操作（如绑定或变更商户提现收款账户）的当前登录密码二次核身契约。
 *
 * <p>密码哈希存储、常量时间比对及防爆破速率控制统一封装在 {@code euframe-user} 模块内部，
 * 消费方模块仅传递已认证用户标识与待核验密码明文，不接触底层凭证存储结构。</p>
 */
public interface AccountPasswordVerifier {

    /**
     * 校验指定活跃用户的当前登录密码。
     *
     * @param userId      当前已认证用户主键
     * @param rawPassword 用户提交的当前登录密码明文
     * @throws com.eypasoft.euframe.common.exception.BusinessException 密码不匹配（403）、账号不可用（403）或尝试超限（429）
     */
    void verifyCurrentPassword(long userId, String rawPassword);
}
