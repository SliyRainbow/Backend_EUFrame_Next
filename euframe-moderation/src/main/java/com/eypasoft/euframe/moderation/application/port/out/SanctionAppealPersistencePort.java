package com.eypasoft.euframe.moderation.application.port.out;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface SanctionAppealPersistencePort {

    /**
     * 插入一条 PENDING 申诉；若同一 sanction_id 已存在 PENDING 申诉则返回 empty。
     */
    Optional<AppealRow> insertPending(long sanctionId, long userId, String reason);

    Optional<AppealRow> findById(long appealId);

    /** 按处罚 ID 批量查每条处罚最新的一条申诉。 */
    Map<Long, AppealRow> findLatestBySanctionIds(Collection<Long> sanctionIds);

    /** status 为 null 表示不过滤。 */
    List<AppealRow> page(String status, long offset, int limit);

    long count(String status);

    /** 仅 PENDING 可审核；命中返回更新后的行。 */
    Optional<AppealRow> markHandled(long appealId, String status, String reviewNote, long reviewedBy);

    record AppealRow(
            long id,
            long sanctionId,
            long userId,
            String reason,
            String status,
            Long reviewedBy,
            String reviewNote,
            Instant reviewedAt,
            Instant createdAt
    ) { }
}
