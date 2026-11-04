package com.eypasoft.euframe.moderation.application.port.in;

import java.time.Instant;
import java.util.Optional;

/**
 * 「这个人现在能不能发言」——由 moderation 模块实现，业务域在产出内容前调用。
 *
 * 放在 contract 里而不是让 forum/interaction 直接依赖 moderation：
 * 各域已经为了 ReportTargetResolver 依赖了这个契约模块，复用同一条边界，
 * 不新增模块间耦合。
 */
public interface UserSanctionQuery {

    /** 当前生效的禁言；没有则 empty。实现方需保证这是一次轻量、可频繁调用的查询。 */
    Optional<ActiveMute> findActiveMute(long userId);
    java.util.Set<Long> findMutedUserIds(java.util.Collection<Long> userIds);

    /**
     * @param expiresAt 到期时间；null 表示永久禁言（需人工撤销）
     * @param reason    处置理由，可为空串
     */
    record ActiveMute(Instant expiresAt, String reason) { }
}
