package com.eypasoft.euframe.content.service;

import com.eypasoft.euframe.common.utils.HtmlEscapeUtil;
import com.eypasoft.euframe.content.entity.Comment;
import com.eypasoft.euframe.content.entity.Resource;
import com.eypasoft.euframe.content.entity.ResourceFavorite;
import com.eypasoft.euframe.content.entity.ResourceLike;
import com.eypasoft.euframe.content.repository.CommentRepository;
import com.eypasoft.euframe.content.repository.ResourceFavoriteRepository;
import com.eypasoft.euframe.content.repository.ResourceLikeRepository;
import com.eypasoft.euframe.content.repository.ResourceRepository;
import com.eypasoft.euframe.user.entity.User;
import com.eypasoft.euframe.user.service.IUserService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * 资源互动服务：点赞、收藏、评论。
 *
 * 从 ResourceService 拆出来的原因：
 *   - ResourceService 357 行混杂 feed / detail / interaction / publish 四类职责，违反 SRP；
 *   - 互动接口的并发模式（同一对 user_id + resource_id 重复点击）和 feed / detail 完全不同，
 *     抽出来便于针对性加索引、加缓存、加唯一约束兜底。
 *
 * ResourceService 仍作为"资源外观"对外暴露 toggleLike / toggleFavorite / addComment，
 * 内部委托给本类——保留旧接口避免上游 Controller / 测试改写。
 */
@Service
public class ResourceInteractionService {

    @Autowired
    private ResourceRepository resourceRepository;
    @Autowired
    private ResourceLikeRepository likeRepository;
    @Autowired
    private ResourceFavoriteRepository favoriteRepository;
    @Autowired
    private CommentRepository commentRepository;
    @Autowired
    private com.eypasoft.euframe.content.repository.CommentLikeRepository commentLikeRepository;
    @Autowired
    private IUserService userService;

    /**
     * 切换点赞状态：删了即取消、没删到则新增；新增时若并发已写入就吞 DataIntegrityViolation。
     * 同时增减 Resource.likeCount 计数（同事务内更新，避免计数漂移）。
     */
    @Transactional
    public boolean toggleLike(Long userId, Long resourceId) {
        Optional<Resource> resourceOpt = resourceRepository.findById(resourceId);
        int deleted = likeRepository.deleteByUserIdAndResourceIdReturning(userId, resourceId);
        if (deleted > 0) {
            resourceOpt.ifPresent(r -> r.setLikeCount(Math.max(0, safeCount(r.getLikeCount()) - 1)));
            return false;
        }
        ResourceLike like = new ResourceLike();
        like.setUserId(userId);
        like.setResourceId(resourceId);
        try {
            likeRepository.save(like);
            resourceOpt.ifPresent(r -> r.setLikeCount(safeCount(r.getLikeCount()) + 1));
            return true;
        } catch (DataIntegrityViolationException e) {
            // 并发下另一线程刚 save 完，唯一约束触发——视为点赞成功
            return true;
        }
    }

    @Transactional
    public boolean toggleFavorite(Long userId, Long resourceId) {
        int deleted = favoriteRepository.deleteByUserIdAndResourceIdReturning(userId, resourceId);
        if (deleted > 0) return false;
        ResourceFavorite fav = new ResourceFavorite();
        fav.setUserId(userId);
        fav.setResourceId(resourceId);
        try {
            favoriteRepository.save(fav);
            return true;
        } catch (DataIntegrityViolationException e) {
            return true;
        }
    }

    /**
     * 添加评论。content 在入库前 HTML 转义，防止前端 v-html 误用造成 XSS。
     * CommentPublishDTO 已限制 2000 字上限，这里不再二次校验。
     */
    @Transactional
    public Comment addComment(Long userId, Long resourceId, String content, Long parentId, Long replyToUserId) {
        Comment c = new Comment();
        c.setUserId(userId);
        c.setResourceId(resourceId);
        c.setContent(HtmlEscapeUtil.escape(content));
        c.setParentId(parentId);
        c.setReplyToUserId(replyToUserId);
        c.setLikeCount(0);
        c.setIsLiked(false);
        Comment saved = commentRepository.save(c);

        // 填充 transient user 字段——前端 CommentPanel 用 comment.user.nickname 渲染评论作者。
        // 不填的话前端拿到 user=null，buildComment 兜底成"匿名用户"，用户体验是评论刚发出去
        // 显示匿名，刷新页面后才有真实昵称（下一次 getCommentsByResourceId 会批量填 user）。
        // 这里复用同一个 userService 单点查询，多一次轻量 DB 查找换正确的即时 UI。
        User author = userService.getById(userId);
        if (author != null) saved.setUser(author);
        if (replyToUserId != null) {
            User replyTo = userService.getById(replyToUserId);
            if (replyTo != null) saved.setReplyToUser(replyTo);
        }
        return saved;
    }

    /**
     * 切换评论点赞：返回操作完成后的状态（true=已点赞 / false=已取消）。
     *
     * 用 deleteByUserIdAndCommentIdReturning 的"删了几行决定分支"模式消除 check-then-act：
     * - 删到 1 行 → 之前已点赞 → 取消，likeCount -1
     * - 删到 0 行 → 之前未点赞 → 新增，likeCount +1
     *
     * 同事务内更新 Comment.likeCount，避免计数与点赞表状态漂移。
     * 并发下唯一约束兜底 DataIntegrityViolation——同 toggleLike 同款。
     */
    @Transactional
    public boolean toggleCommentLike(Long userId, Long commentId) {
        Optional<Comment> commentOpt = commentRepository.findById(commentId);
        if (commentOpt.isEmpty()) return false;
        Comment comment = commentOpt.get();

        int deleted = commentLikeRepository.deleteByUserIdAndCommentIdReturning(userId, commentId);
        if (deleted > 0) {
            comment.setLikeCount(Math.max(0, safeCount(comment.getLikeCount()) - 1));
            commentRepository.save(comment);
            return false;
        }

        com.eypasoft.euframe.content.entity.CommentLike like = new com.eypasoft.euframe.content.entity.CommentLike();
        like.setUserId(userId);
        like.setCommentId(commentId);
        try {
            commentLikeRepository.save(like);
        } catch (DataIntegrityViolationException e) {
            // 并发下另一线程刚 save 完——视为已点赞成功，吞掉异常但不再加计数
            return true;
        }
        comment.setLikeCount(safeCount(comment.getLikeCount()) + 1);
        commentRepository.save(comment);
        return true;
    }

    private int safeCount(Integer n) { return n == null ? 0 : n; }
}
