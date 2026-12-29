package com.eypasoft.euframe.moderation.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface UserSanctionPersistencePort {
    /** 当前生效（未撤销且未过期）的禁言。 */
    Optional<SanctionRow> findActive(long userId);
    Optional<SanctionRow> findById(long sanctionId);
    java.util.Map<Long, SanctionRow> findByIds(java.util.Collection<Long> sanctionIds);
    java.util.Set<Long> findActiveUserIds(java.util.Collection<Long> userIds);
    void lockUser(long userId);
    /** Lock target/operator role snapshots in ID order while a sanction is decided. */
    java.util.Map<Long, Subject> lockSubjects(long userId, long operatorId);
    SanctionRow insertMute(long userId, long issuedBy, Instant expiresAt, String reason);
    /** 撤销该用户所有生效中的禁言，返回受影响行数。 */
    int revokeActive(long userId, long revokedBy);
    /** 若指定处罚当前仍在生效则撤销，返回受影响行数。 */
    int revokeByIdIfActive(long sanctionId, long revokedBy);
    List<SanctionRow> history(long userId, int limit);
    record Subject(String role, boolean active) { }

    record SanctionRow(
            long id,
            long userId,
            String type,
            String reason,
            long issuedBy,
            Instant startsAt,
            Instant expiresAt,
            Instant revokedAt,
            boolean active
    ) { }
}
