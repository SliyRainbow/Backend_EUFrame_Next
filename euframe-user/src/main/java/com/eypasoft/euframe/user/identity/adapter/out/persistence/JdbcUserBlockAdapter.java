package com.eypasoft.euframe.user.identity.adapter.out.persistence;

import com.eypasoft.euframe.common.utils.AvatarUrlNormalizer;
import com.eypasoft.euframe.common.utils.JdbcValues;
import com.eypasoft.euframe.user.identity.application.port.in.ManageUserBlockUseCase.BlockedUserView;
import com.eypasoft.euframe.user.identity.application.port.out.UserBlockPersistencePort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Repository
public class JdbcUserBlockAdapter implements UserBlockPersistencePort {

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate namedJdbc;

    public JdbcUserBlockAdapter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.namedJdbc = new NamedParameterJdbcTemplate(jdbc);
    }

    @Override
    public List<BlockedUserView> listBlocked(long blockerId) {
        return jdbc.query("""
                SELECT b.blocked_id, u.username, u.nickname, u.avatar, b.created_at
                FROM identity.user_block b
                JOIN identity.user_account u ON u.id = b.blocked_id
                WHERE b.blocker_id = ?
                ORDER BY b.created_at DESC
                LIMIT 200
                """, (rs, rowNum) -> new BlockedUserView(
                rs.getLong("blocked_id"),
                rs.getString("username"),
                rs.getString("nickname"),
                AvatarUrlNormalizer.normalizeForResponse(rs.getString("avatar")),
                JdbcValues.timestampInstant(rs, "created_at")
        ), blockerId);
    }

    @Override
    public boolean exists(long blockerId, long targetUserId) {
        Boolean found = jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM identity.user_block WHERE blocker_id = ? AND blocked_id = ?)",
                Boolean.class, blockerId, targetUserId);
        return Boolean.TRUE.equals(found);
    }

    @Override
    public Set<Long> findBlockerIdsForBlocked(Collection<Long> candidateBlockerIds, long blockedUserId) {
        if (candidateBlockerIds == null || candidateBlockerIds.isEmpty() || blockedUserId <= 0) {
            return Set.of();
        }
        Set<Long> validBlockerIds = new LinkedHashSet<>();
        for (Long blockerId : candidateBlockerIds) {
            if (blockerId != null && blockerId > 0 && blockerId != blockedUserId) {
                validBlockerIds.add(blockerId);
            }
        }
        if (validBlockerIds.isEmpty()) {
            return Set.of();
        }
        List<Long> blockers = namedJdbc.queryForList("""
                SELECT blocker_id
                FROM identity.user_block
                WHERE blocker_id IN (:blockerIds)
                  AND blocked_id = :blockedId
                """, Map.of("blockerIds", validBlockerIds, "blockedId", blockedUserId), Long.class);
        return Set.copyOf(blockers);
    }

    @Override
    public boolean existsBetween(long userIdA, long userIdB) {
        Boolean found = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM identity.user_block
                    WHERE (blocker_id = ? AND blocked_id = ?)
                       OR (blocker_id = ? AND blocked_id = ?)
                )
                """, Boolean.class, userIdA, userIdB, userIdB, userIdA);
        return Boolean.TRUE.equals(found);
    }

    @Override
    public List<Long> findBlockedUserIds(long blockerId, int limit) {
        if (limit <= 0) {
            return List.of();
        }
        return jdbc.queryForList("""
                SELECT blocked_id
                FROM identity.user_block
                WHERE blocker_id = ?
                ORDER BY created_at DESC
                LIMIT ?
                """, Long.class, blockerId, limit);
    }

    @Override
    public void insert(long blockerId, long targetUserId) {
        jdbc.update("""
                INSERT INTO identity.user_block (blocker_id, blocked_id)
                VALUES (?, ?)
                ON CONFLICT (blocker_id, blocked_id) DO NOTHING
                """, blockerId, targetUserId);
    }

    @Override
    public void delete(long blockerId, long targetUserId) {
        jdbc.update("DELETE FROM identity.user_block WHERE blocker_id = ? AND blocked_id = ?", blockerId, targetUserId);
    }
}
