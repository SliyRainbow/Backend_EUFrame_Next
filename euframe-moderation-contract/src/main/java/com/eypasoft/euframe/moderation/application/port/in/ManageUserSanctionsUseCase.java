package com.eypasoft.euframe.moderation.application.port.in;

import java.time.Instant;
import java.util.List;

/** 管理端禁言处置。与举报工单解耦：也可以不经举报直接处置。 */
public interface ManageUserSanctionsUseCase {

    /**
     * 禁言。同一用户已有生效禁言时按「续期」处理：撤旧下新，避免叠加出多条生效记录。
     *
     * @param days 禁言天数；null 或 <= 0 表示永久（需人工撤销）
     */
    SanctionRecord mute(long userId, long operatorId, Integer days, String reason);

    /** 撤销该用户当前生效的禁言；本来就没有生效禁言时抛业务异常。 */
    void unmute(long userId, long operatorId);

    /** 处置历史（含已撤销/已过期），倒序。 */
    List<SanctionRecord> history(long userId, int limit);

    record SanctionRecord(
            String id,
            String userId,
            String type,
            String reason,
            String issuedBy,
            /** 处置人的称呼，后台历史直接显示；账号已不在时为「用户 + id」 */
            String issuedByName,
            Instant startsAt,
            Instant expiresAt,
            Instant revokedAt,
            /** 当前是否仍在生效（未撤销且未过期） */
            boolean active
    ) { }
}
