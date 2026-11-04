package com.eypasoft.euframe.user.api;

import com.eypasoft.euframe.common.security.AuthenticatedAccount;

import java.time.Instant;
import java.util.Optional;

/**
 * 内容分级通行证的管理契约。管理端调用（仅 ADMIN）的授权由管理端控制器负责，实现里再查一次操作人是不是管理员。
 *
 * <p>用户自己买通行证不走这里：那是用户中心的购买流程，扣钱包、记账与发放在同一个事务里。</p>
 */
public interface ContentAccessPassAdministration {

    /** 用户当前未撤销的通行证（可能已到期，`active` 会反映）。 */
    Optional<PassView> findCurrent(long userId);

    /**
     * 授予或调整通行证。若用户已有未撤销的通行证（含已到期的），在原行上更新，
     * 保证任意时刻一个用户至多一条未撤销记录（与 uk_content_access_pass_active 一致）。
     *
     * @param operator 操作的管理员；不是管理员（包括为空）一律 403
     */
    PassView grant(long userId, GrantCommand command, AuthenticatedAccount operator);

    /** 撤销当前通行证。无未撤销通行证时为业务错误。 */
    void revoke(long userId, AuthenticatedAccount operator);

    /** @param maxRating TEEN / MATURE / ADULT；@param expiresAt 空表示永久 */
    record GrantCommand(String maxRating, Instant expiresAt, String note) { }

    /** @param method LEGACY_VIP / ADMIN_GRANT / PURCHASE */
    record PassView(
            Long id, Long userId, String maxRating, String method,
            Long grantedBy, Instant grantedAt, Instant expiresAt,
            String note, boolean active
    ) { }
}
