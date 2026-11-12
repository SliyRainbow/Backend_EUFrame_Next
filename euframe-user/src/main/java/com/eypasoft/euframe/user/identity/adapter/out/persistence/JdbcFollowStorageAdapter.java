package com.eypasoft.euframe.user.identity.adapter.out.persistence;

import com.eypasoft.euframe.user.identity.application.port.out.FollowStoragePort;
import com.eypasoft.euframe.user.identity.application.port.out.FollowQueryPort;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;

@Repository
public class JdbcFollowStorageAdapter implements FollowStoragePort, FollowQueryPort {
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
    public PageResult<Long> accountIds(Long userId, boolean following, PageWindow page) {
        String ownerColumn = following ? "follower_id" : "following_id";
        String relatedColumn = following ? "following_id" : "follower_id";
        var parameters = Map.of("userId", userId, "limit", page.size(), "offset", page.offset());
        long total = jdbc.queryForObject("SELECT count(*) FROM identity.user_follow WHERE " + ownerColumn + " = :userId",
                parameters, Long.class);
        List<Long> ids = jdbc.queryForList("SELECT " + relatedColumn + " FROM identity.user_follow WHERE "
                + ownerColumn + " = :userId ORDER BY id DESC LIMIT :limit OFFSET :offset", parameters, Long.class);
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
     * 一条语句完成「目标存在才插、已经关注就不动」：目标不存在时 SELECT 取不到行，
     * 已经关注时撞 uk_user_follow_pair 被 ON CONFLICT 吞掉——并发的两次关注也只会留下一行，
     * 不会有一方以唯一约束异常告终（那会把整个事务标记为只能回滚）。
     *
     * <p>目标不是正常账号时同样取不到行：封禁与系统占位账号不接受新的关注。</p>
     *
     * <p>这几种情况插入行数都是 0，只在这时补一次判断来区分：关系本来就在，就算关注成功（幂等）。</p>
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
