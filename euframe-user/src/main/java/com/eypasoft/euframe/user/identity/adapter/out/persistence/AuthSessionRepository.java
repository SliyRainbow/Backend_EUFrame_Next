package com.eypasoft.euframe.user.identity.adapter.out.persistence;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface AuthSessionRepository extends JpaRepository<AuthSession, Long> {

    boolean existsByIdAndUserIdAndRevokedAtIsNullAndExpiresAtAfter(Long id, Long userId, Instant at);

    @Query(value = """
            SELECT s.*
            FROM identity.auth_session s
            WHERE s.user_id = :userId
              AND s.revoked_at IS NULL
              AND s.rotated_at IS NULL
              AND s.expires_at > :at
              AND NOT EXISTS (
                  SELECT 1 FROM identity.personal_access_token t
                  WHERE t.session_id = s.id
              )
            ORDER BY s.issued_at DESC, s.id DESC
            """, nativeQuery = true)
    List<AuthSession> findActiveInteractiveSessions(Long userId, Instant at);

    @Query(value = """
            SELECT EXISTS (
                SELECT 1 FROM identity.personal_access_token t
                WHERE t.session_id = :sessionId
            )
            """, nativeQuery = true)
    boolean isPersonalAccessTokenSession(Long sessionId);

    @Modifying
    @Query(value = """
            UPDATE identity.auth_session s
            SET revoked_at = :at
            WHERE s.user_id = :userId
              AND s.family_id <> :excludedFamilyId
              AND s.revoked_at IS NULL
              AND s.expires_at > :at
              AND NOT EXISTS (
                  SELECT 1 FROM identity.personal_access_token t
                  WHERE t.session_id = s.id
              )
            """, nativeQuery = true)
    int revokeOtherInteractiveSessions(Long userId, Long excludedFamilyId, Instant at);

    @Query("select s.userId from AuthSession s where s.refreshSelector = :selector")
    Optional<Long> findOwnerIdBySelector(String selector);

    /** 轮换必须持有行锁：并发提交同一 selector 时只有一个事务能完成替换。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from AuthSession s where s.refreshSelector = :selector")
    Optional<AuthSession> findBySelectorForUpdate(String selector);

    /**
     * 撤销家族内全部仍存活的会话。expiresAt > :at 与 ck_auth_session_revocation 对齐：
     * 已过期的行本来就不可能再刷新，跳过它们避免 revoked_at 晚于 expires_at 的非法写入。
     */
    @Modifying
    @Query("update AuthSession s set s.revokedAt = :at where s.userId = :userId"
            + " and s.familyId = :familyId and s.revokedAt is null and s.expiresAt > :at")
    int revokeFamily(Long userId, Long familyId, Instant at);

    /** 用户撤销指定 OAuth 应用授权或应用密钥轮换时，立即终止相关会话。 */
    @Modifying
    @Query("update AuthSession s set s.revokedAt = :at where s.userId = :userId"
            + " and s.applicationId = :applicationId and s.revokedAt is null and s.expiresAt > :at")
    int revokeByUserAndApplication(Long userId, UUID applicationId, Instant at);

    @Modifying
    @Query("update AuthSession s set s.revokedAt = :at where s.applicationId = :applicationId"
            + " and s.revokedAt is null and s.expiresAt > :at")
    int revokeByApplication(UUID applicationId, Instant at);

    /** 管理端强制下线：同 revokeFamily 的存活语义。 */
    @Modifying
    @Query("update AuthSession s set s.revokedAt = :at where s.userId = :userId"
            + " and s.revokedAt is null and s.expiresAt > :at")
    int revokeAllForUser(Long userId, Instant at);

    /** Delete from the oldest end of each chain, preserving rotation/FK constraints. */
    @Transactional
    @Modifying
    @Query(value = """
            DELETE FROM identity.auth_session WHERE id IN (
                SELECT s.id FROM identity.auth_session s
                WHERE s.expires_at < :cutoff
                  AND NOT EXISTS (SELECT 1 FROM identity.auth_session previous WHERE previous.replaced_by_id = s.id)
                ORDER BY s.expires_at, s.id LIMIT :limit FOR UPDATE OF s SKIP LOCKED
            )
            """, nativeQuery = true)
    int deleteExpiredBatch(Instant cutoff, int limit);

    /** 从 auth_session_id_seq 取下一个值：登录开新族时的 family_id 来源（与主键同源，不可复用）。 */
    @Query(value = "select nextval('identity.auth_session_id_seq')", nativeQuery = true)
    long nextFamilyId();
}
