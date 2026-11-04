package com.eypasoft.euframe.user.identity.adapter.out.persistence;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface UserFollowRepository extends JpaRepository<UserFollow, Long> {

    // 统计关注了多少人
    long countByFollowerId(Long followerId);

    // 统计有多少粉丝
    long countByFollowingId(Long followingId);

    // 检查是否已关注
    boolean existsByFollowerIdAndFollowingId(Long followerId, Long followingId);

    // 关注 / 取关的写操作在 JdbcFollowStorageAdapter（幂等写法需要 ON CONFLICT，JPA 表达不了）

    // 【新增】分页查询某人的粉丝列表 (查询谁关注了 followingId)
    Page<UserFollow> findByFollowingId(Long followingId, Pageable pageable);

    // 【新增】分页查询某人的关注列表 (查询 followerId 关注了谁)
    Page<UserFollow> findByFollowerId(Long followerId, Pageable pageable);
}

