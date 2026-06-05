package com.eypasoft.euframe.content.repository;

import com.eypasoft.euframe.content.entity.CommentLike;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface CommentLikeRepository extends JpaRepository<CommentLike, Long> {
    // 检查是否点过赞
    boolean existsByUserIdAndCommentId(Long userId, Long commentId);

    // 取消点赞
    void deleteByUserIdAndCommentId(Long userId, Long commentId);

    /**
     * 原子 delete-returning：跟 UserFollow.deleteByFollowerIdAndFollowingIdReturning 同款机制——
     * 让 service 层用"先尝试删，删了几行决定走 like 还是 unlike 分支"消除 check-then-act 竞态。
     */
    @Modifying
    @Query("delete from CommentLike cl where cl.userId = :userId and cl.commentId = :commentId")
    int deleteByUserIdAndCommentIdReturning(Long userId, Long commentId);

    // 【核心】批量查询某用户对这一批评论的点赞记录 (解决刷新后状态丢失的关键)
    List<CommentLike> findByUserIdAndCommentIdIn(Long userId, List<Long> commentIds);
}