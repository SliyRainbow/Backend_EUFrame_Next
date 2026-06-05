package com.eypasoft.euframe.content.repository;

import com.eypasoft.euframe.content.entity.ResourceLike;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

@Repository
public interface ResourceLikeRepository extends JpaRepository<ResourceLike, Long> {
    boolean existsByUserIdAndResourceId(Long userId, Long resourceId);
    void deleteByUserIdAndResourceId(Long userId, Long resourceId);

    /**
     * 删除并返回受影响行数。toggleLike 用它做"删了几行"判断已点赞还是未点赞，
     * 避免 check-then-act 在并发下产生重复 like 行（即便有唯一约束，也能避免不必要的异常路径）。
     */
    @Modifying
    @Query("delete from ResourceLike rl where rl.userId = :userId and rl.resourceId = :resourceId")
    int deleteByUserIdAndResourceIdReturning(Long userId, Long resourceId);
}

