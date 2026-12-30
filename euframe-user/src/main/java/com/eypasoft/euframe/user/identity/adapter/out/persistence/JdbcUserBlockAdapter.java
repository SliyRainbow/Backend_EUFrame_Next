package com.eypasoft.euframe.user.identity.adapter.out.persistence;

import com.eypasoft.euframe.common.utils.AvatarUrlNormalizer;
import com.eypasoft.euframe.user.identity.application.port.in.ManageUserBlockUseCase.BlockedUserView;
import com.eypasoft.euframe.user.identity.application.port.out.UserBlockPersistencePort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.List;

@Repository
public class JdbcUserBlockAdapter implements UserBlockPersistencePort {

    private final JdbcTemplate jdbc;

    public JdbcUserBlockAdapter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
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
                """, (rs, rowNum) -> {
            Timestamp created = rs.getTimestamp("created_at");
            return new BlockedUserView(
                    rs.getLong("blocked_id"),
                    rs.getString("username"),
                    rs.getString("nickname"),
                    AvatarUrlNormalizer.normalizeForResponse(rs.getString("avatar")),
                    created == null ? null : created.toInstant()
            );
        }, blockerId);
    }

    @Override
    public boolean exists(long blockerId, long targetUserId) {
        Boolean found = jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM identity.user_block WHERE blocker_id = ? AND blocked_id = ?)",
                Boolean.class, blockerId, targetUserId);
        return Boolean.TRUE.equals(found);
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
