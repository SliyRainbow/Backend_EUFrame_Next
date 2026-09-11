package com.eypasoft.euframe.user.identity.adapter.out.persistence;

import com.eypasoft.euframe.user.identity.adapter.out.persistence.UserFollow;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

@Repository
public interface UserFollowRepository extends JpaRepository<UserFollow, Long> {

    // 统计关注了多少人
    long countByFollowerId(Long followerId);

    // 统计有多少粉丝
    long countByFollowingId(Long followingId);

    // 检查是否已关注
    boolean existsByFollowerIdAndFollowingId(Long followerId, Long followingId);

    // 取消关注
    void deleteByFollowerIdAndFollowingId(Long followerId, Long followingId);

    /**
     * 取消关注并返回受影响行数。
     *
     * Spring Data 的 deleteBy* 衍生方法不返回行数（旧方法签名 void），
     * 没法用来"先删后判断"消除 check-then-act。这里用 @Modifying + JPQL
     * 自定义一条带返回值的 delete，followUser 的并发竞态修复依赖它。
     */
    @Modifying
    @Query("delete from UserFollow uf where uf.followerId = :followerId and uf.followingId = :followingId")
    int deleteByFollowerIdAndFollowingIdReturning(Long followerId, Long followingId);

    // 【新增】分页查询某人的粉丝列表 (查询谁关注了 followingId)
    Page<UserFollow> findByFollowingId(Long followingId, Pageable pageable);

    // 【新增】分页查询某人的关注列表 (查询 followerId 关注了谁)
    Page<UserFollow> findByFollowerId(Long followerId, Pageable pageable);
}

