package com.eypasoft.euframe.user.identity.application.port.out;

import com.eypasoft.euframe.user.identity.application.EmailVerificationPurpose;

import java.time.Duration;

/**
 * 邮箱验证码的存储：只存摘要。同一用途、邮箱、账号只有一张，新的覆盖旧的。
 * 时间一律取数据库时钟，应用与数据库的时钟差不影响过期判定。
 */
public interface EmailVerificationStore {

    /** 存一张新码（覆盖旧的，错误次数清零），并顺手清掉早已过期的行 */
    void save(EmailVerificationPurpose purpose, String email, Long userId, String digest, Duration lifetime);

    /** 摘要对得上、没过期、没用过、没错满次数时用掉它；在调用方的事务里执行，调用方回滚时它也恢复可用 */
    boolean consume(EmailVerificationPurpose purpose, String email, Long userId, String digest, int maxAttempts);

    /**
     * 记一次填错，在独立事务里提交：填错之后调用方的事务会回滚，错误次数不能跟着丢。
     *
     * @return 记上之后的错误次数；没有可用的码（没发过、过期、用过）时为 -1
     */
    int recordFailure(EmailVerificationPurpose purpose, String email, Long userId, int maxAttempts);
}
