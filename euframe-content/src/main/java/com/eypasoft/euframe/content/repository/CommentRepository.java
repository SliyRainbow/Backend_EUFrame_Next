package com.eypasoft.euframe.content.repository;

import com.eypasoft.euframe.content.entity.Comment;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface CommentRepository extends JpaRepository<Comment, Long> {

    /**
     * 获取资源详情页的评论列表（通常全量展示或由前端处理层级）。
     * 评论非常多时会拉爆响应——优先用分页版本 findByResourceIdAndParentIdIsNull (Pageable)。
     */
    List<Comment> findByResourceIdOrderByCreateTimeDesc(Long resourceId);

    /**
     * 资源详情页评论分页：只取根评论（parentId IS NULL），子评论由 service 层另行批量加载并挂到 children。
     * 这样翻页是稳定的——下一页拿的还是根评论，不会被中间穿插的子评论打乱顺序。
     */
    Page<Comment> findByResourceIdAndParentIdIsNullOrderByCreateTimeDesc(Long resourceId, Pageable pageable);

    /**
     * 加载某批根评论的所有子评论（一次性拉取，避免 N+1）。
     */
    List<Comment> findByParentIdInOrderByCreateTimeAsc(List<Long> parentIds);

    /**
     * 获取用户发表的评论（分页）
     */
    Page<Comment> findByUserIdOrderByCreateTimeDesc(Long userId, Pageable pageable);

    /**
     * 统计用户发表评论的总数
     */
    long countByUserId(Long userId);

    /**
     * 统计某资源被评论的总数。
     * 给详情页头部"评论 N"徽标 + ResourceDetailDTO.commentCount 用——之前那个数字
     * 错误地映射到了 danmakuCount，所以视频弹幕越多评论数越虚高。
     */
    long countByResourceId(Long resourceId);
}