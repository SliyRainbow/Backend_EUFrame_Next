package com.eypasoft.euframe.content.controller;

import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.content.dto.*;
import com.eypasoft.euframe.content.entity.Comment;
import com.eypasoft.euframe.content.entity.Resource;
import com.eypasoft.euframe.content.service.ResourceService;
import com.eypasoft.euframe.message.service.SocketStatsService;
import com.eypasoft.euframe.user.entity.User;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 资源内容核心控制器 (修复版 - 补全用户资源列表接口)
 */
@RestController
@RequestMapping("/api/content/resources")
public class ResourceController {

    @Autowired
    private ResourceService resourceService;
    @Autowired
    private SocketStatsService socketStatsService;

    /**
     * 获取当前上下文中的用户信息
     */
    private User getCurrentUser() {
        Object principal = SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        return principal instanceof User ? (User) principal : null;
    }

    // ================== 1. 列表分页流 (公共区域) ==================

    @GetMapping
    public Result<CursorPageDTO<ResourceListDTO>> getResources(
            @RequestParam(required = false) String type,
            @RequestParam(defaultValue = "latest") String sort,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int size) {
        return Result.success(resourceService.getResourceFeed(type, sort, cursor, size));
    }

    @GetMapping("/random")
    public Result<List<Resource>> getRandom(
            @RequestParam(required = false) String type,
            @RequestParam(defaultValue = "20") int size) {
        return Result.success(resourceService.getRandomResources(type, size));
    }

    // ================== 2. 详情、交互状态 ==================

    @GetMapping("/{id}")
    public Result<ResourceDetailDTO> getDetail(@PathVariable Long id) {
        // 改走 SecurityContext：cookie 鉴权下不再传 Authorization 头，
        // 但 JwtAuthenticationFilter 会从 cookie 解析后塞进 SecurityContext。
        User u = getCurrentUser();
        Long currentUserId = (u != null) ? u.getId() : null;
        ResourceDetailDTO detail = resourceService.getResourceDetail(id, currentUserId);
        return detail == null ? Result.error(404, "目标资源不存在") : Result.success(detail);
    }

    /**
     * 获取用户对当前资源的实时操作状态 (点赞/收藏)
     */
    @GetMapping("/{id}/status")
    public Result<Map<String, Boolean>> getUserActionStatus(@PathVariable Long id) {
        User user = getCurrentUser();
        if (user == null) {
            return Result.success(Map.of("liked", false, "collected", false));
        }
        return Result.success(resourceService.getUserResourceStatus(user.getId(), id));
    }

    @GetMapping("/{id}/comments")
    public Result<List<Comment>> getComments(@PathVariable Long id) {
        User u = getCurrentUser();
        Long currentUserId = (u != null) ? u.getId() : null;
        return Result.success(resourceService.getCommentsByResourceId(id, currentUserId));
    }

    /**
     * 评论列表分页：用于"加载更多"。首页详情已经带前 20 条评论，
     * 这个端点专用于第 2 页起的懒加载。
     */
    @GetMapping("/{id}/comments/page")
    public Result<Page<Comment>> getCommentsPage(
            @PathVariable Long id,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        User u = getCurrentUser();
        Long currentUserId = (u != null) ? u.getId() : null;
        return Result.success(resourceService.getCommentsPage(id, currentUserId, page, size));
    }

    // ================== 3. 社交动作指令 ==================

    @PostMapping("/{id}/like")
    public Result<Boolean> toggleLike(@PathVariable Long id) {
        User user = getCurrentUser();
        if (user == null) return Result.error(401, "请先登录");
        return Result.success(resourceService.toggleLike(user.getId(), id));
    }

    @PostMapping("/{id}/collect")
    public Result<Boolean> toggleCollect(@PathVariable Long id) {
        User user = getCurrentUser();
        if (user == null) return Result.error(401, "请先登录");
        return Result.success(resourceService.toggleFavorite(user.getId(), id));
    }

    @PostMapping("/{id}/comments")
    public Result<Comment> publishComment(@PathVariable Long id,
                                          @Valid @RequestBody CommentPublishDTO body) {
        User user = getCurrentUser();
        if (user == null) return Result.error(401, "未登录");
        return Result.success(resourceService.addComment(
                user.getId(), id, body.getContent(), body.getParentId(), body.getReplyToUserId()));
    }

    /**
     * 切换评论点赞：toggle 语义，返回操作后的状态（true=已点赞 / false=已取消）。
     * 路径放在资源下而非全局 /comments，跟现有 /resources/{id}/comments 风格对齐。
     */
    @PostMapping("/{id}/comments/{commentId}/like")
    public Result<Boolean> toggleCommentLike(@PathVariable Long id,
                                              @PathVariable Long commentId) {
        User user = getCurrentUser();
        if (user == null) return Result.error(401, "请先登录");
        // resource id 当前不参与业务校验（评论的 resourceId 写在 Comment 表里），
        // 留在 path 里仅作权威定位，方便日后做"该评论必须属于该资源"校验时不用改前端
        return Result.success(resourceService.toggleCommentLike(user.getId(), commentId));
    }

    // ================== 4. 用户个人主页资源接口 (新增修复) ==================

    /**
     * 获取某用户发布的资源列表
     * 对应前端 ContentAPI.userResources -> /api/content/resources/user/{userId}
     */
    @GetMapping("/user/{userId}")
    public Result<Page<Resource>> getUserResources(
            @PathVariable Long userId,
            @RequestParam(required = false) String type,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {

        return Result.success(resourceService.getUserResourcesPage(userId, type, page, size));
    }

    /**
     * 获取某用户收藏的资源列表
     * 对应前端 ContentAPI.userFavorites -> /api/content/resources/user/{userId}/favorites
     */
    @GetMapping("/user/{userId}/favorites")
    public Result<Page<Resource>> getUserFavorites(
            @PathVariable Long userId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {

        return Result.success(resourceService.getUserFavoriteResourcesPage(userId, page, size));
    }

    @GetMapping("/{id}/stats")
    public Result<Map<String, Object>> getResourceStats(@PathVariable Long id) {
        int count = socketStatsService.getOnlineCount(String.valueOf(id));
        return Result.success(Map.of("watching", Math.max(1, count)));
    }

    // ================== 辅助函数 ==================

}
