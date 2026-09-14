package com.eypasoft.euframe.user.identity.adapter.out.persistence;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface AuthSessionRepository extends JpaRepository<AuthSession, Long> {

    /** 轮换必须持有行锁：并发提交同一 selector 时只有一个事务能完成替换。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from AuthSession s where s.refreshSelector = :selector")
    Optional<AuthSession> findBySelectorForUpdate(String selector);

    /** refresh 端点预检用：只读事务内反查归属用户，不能拿悲观锁（PG 只读事务禁止 FOR UPDATE）。 */
    Optional<AuthSession> findByRefreshSelector(String selector);

    List<AuthSession> findByUserIdAndFamilyIdAndRevokedAtIsNull(Long userId, Long familyId);

    /**
     * 撤销家族内全部仍存活的会话。expiresAt > :at 与 ck_auth_session_revocation 对齐：
     * 已过期的行本来就不可能再刷新，跳过它们避免 revoked_at 晚于 expires_at 的非法写入。
     */
    @Modifying
    @Query("update AuthSession s set s.revokedAt = :at where s.userId = :userId"
            + " and s.familyId = :familyId and s.revokedAt is null and s.expiresAt > :at")
    int revokeFamily(Long userId, Long familyId, Instant at);

    /** 管理端强制下线：同 revokeFamily 的存活语义。 */
    @Modifying
    @Query("update AuthSession s set s.revokedAt = :at where s.userId = :userId"
            + " and s.revokedAt is null and s.expiresAt > :at")
    int revokeAllForUser(Long userId, Instant at);

    /** 只读清理任务用：撤销与过期行按 expires_at 升序批量取。 */
    @Query("select s from AuthSession s where s.revokedAt is null and s.expiresAt < :cutoff"
            + " order by s.expiresAt asc")
    List<AuthSession> findExpired(Instant cutoff);

    @Modifying
    @Query("delete from AuthSession s where s.expiresAt < :cutoff and s.rotatedAt is not null")
    int deleteRotatedBefore(Instant cutoff);

    /** 从 auth_session_id_seq 取下一个值：登录开新族时的 family_id 来源（与主键同源，不可复用）。 */
    @Query(value = "select nextval('identity.auth_session_id_seq')", nativeQuery = true)
    long nextFamilyId();
}
