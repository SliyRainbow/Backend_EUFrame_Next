package com.eypasoft.euframe.user.identity.adapter.out.persistence;

import com.eypasoft.euframe.user.identity.application.port.out.FollowPersistencePort;
import com.eypasoft.euframe.user.identity.application.port.out.FollowQueryPort;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;

@Repository
public class JdbcFollowStorageAdapter implements FollowPersistencePort, FollowQueryPort {
    private final NamedParameterJdbcTemplate jdbc;

    public JdbcFollowStorageAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean isFollowing(Long followerId, Long followingId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM identity.user_follow
                               WHERE follower_id = :followerId AND following_id = :followingId)
                """, Map.of("followerId", followerId, "followingId", followingId), Boolean.class));
    }

    @Override
    public long followerCount(Long userId) {
        return jdbc.queryForObject("SELECT count(*) FROM identity.user_follow WHERE following_id = :userId",
                Map.of("userId", userId), Long.class);
    }

    @Override
    public long followingCount(Long userId) {
        return jdbc.queryForObject("SELECT count(*) FROM identity.user_follow WHERE follower_id = :userId",
                Map.of("userId", userId), Long.class);
    }

    @Override
    public ProfileFollowSummary profileSummary(Long targetUserId, Long viewerUserId) {
        if (viewerUserId == null || viewerUserId.equals(targetUserId)) {
            return jdbc.queryForObject("""
                    SELECT
                        (SELECT count(*) FROM identity.user_follow WHERE following_id = :targetUserId) AS follower_count,
                        (SELECT count(*) FROM identity.user_follow WHERE follower_id = :targetUserId) AS following_count,
                        false AS viewer_follows_target,
                        false AS target_follows_viewer
                    """, Map.of("targetUserId", targetUserId),
                    (rs, rowNum) -> new ProfileFollowSummary(
                            rs.getLong("follower_count"),
                            rs.getLong("following_count"),
                            rs.getBoolean("viewer_follows_target"),
                            rs.getBoolean("target_follows_viewer")));
        }
        return jdbc.queryForObject("""
                SELECT
                    (SELECT count(*) FROM identity.user_follow WHERE following_id = :targetUserId) AS follower_count,
                    (SELECT count(*) FROM identity.user_follow WHERE follower_id = :targetUserId) AS following_count,
                    EXISTS (SELECT 1 FROM identity.user_follow
                            WHERE follower_id = :viewerUserId AND following_id = :targetUserId) AS viewer_follows_target,
                    EXISTS (SELECT 1 FROM identity.user_follow
                            WHERE follower_id = :targetUserId AND following_id = :viewerUserId) AS target_follows_viewer
                """, Map.of("targetUserId", targetUserId, "viewerUserId", viewerUserId),
                (rs, rowNum) -> new ProfileFollowSummary(
                        rs.getLong("follower_count"),
                        rs.getLong("following_count"),
                        rs.getBoolean("viewer_follows_target"),
                        rs.getBoolean("target_follows_viewer")));
    }

    @Override
    public PageResult<Long> accountIds(Long userId, boolean following, PageWindow page) {
        String ownerColumn = following ? "follower_id" : "following_id";
        String relatedColumn = following ? "following_id" : "follower_id";
        var parameters = Map.of("userId", userId, "limit", page.size(), "offset", page.offset());
        long total = jdbc.queryForObject("SELECT count(*) FROM identity.user_follow WHERE " + ownerColumn + " = :userId",
                parameters, Long.class);
        List<Long> ids = jdbc.queryForList("SELECT " + relatedColumn + " FROM identity.user_follow WHERE "
                + ownerColumn + " = :userId ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset",
                parameters, Long.class);
        return PageResult.of(ids, page, total);
    }

    /** 走 (follower_id, created_at DESC, id DESC) 索引取前 limit 条，再按主键回表确认账号状态。 */
    @Override
    public List<Long> findFollowedActiveAccountIds(long followerId, int limit) {
        return jdbc.queryForList("""
                SELECT f.following_id
                FROM identity.user_follow f
                JOIN identity.user_account u ON u.id = f.following_id
                WHERE f.follower_id = :followerId AND u.status = 1
                ORDER BY f.created_at DESC, f.id DESC
                LIMIT :limit
                """, Map.of("followerId", followerId, "limit", limit), Long.class);
    }

    /**
     * 通过单条条件插入原子保障「目标为正常账号且未重复关注」：封禁与系统账号不产生行，
     * 并发重复关注由 {@code ON CONFLICT DO NOTHING} 幂等吸收而不使外层事务回滚。
     */
    @Override
    public boolean follow(long followerId, long followingId) {
        Map<String, Long> pair = Map.of("followerId", followerId, "followingId", followingId);
        int inserted = jdbc.update("""
                INSERT INTO identity.user_follow (follower_id, following_id)
                SELECT :followerId, u.id FROM identity.user_account u WHERE u.id = :followingId AND u.status = 1
                ON CONFLICT (follower_id, following_id) DO NOTHING
                """, pair);
        return inserted > 0 || Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM identity.user_follow
                               WHERE follower_id = :followerId AND following_id = :followingId)
                """, pair, Boolean.class));
    }

    @Override
    public boolean unfollow(long followerId, long followingId) {
        return jdbc.update("""
                DELETE FROM identity.user_follow
                WHERE follower_id = :followerId AND following_id = :followingId
                """, Map.of("followerId", followerId, "followingId", followingId)) > 0;
    }
}
