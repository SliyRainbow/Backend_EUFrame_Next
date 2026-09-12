package com.eypasoft.euframe.admin.controller;

import org.springframework.security.access.prepost.PreAuthorize;

import com.eypasoft.euframe.admin.dto.AdminForumDTO;
import com.eypasoft.euframe.admin.service.AdminForumService;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.forum.application.query.ForumAdministrationView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 论坛管理端：版块 CRUD、帖子审核/处置/回收站、回复删除、举报处置。SecurityConfig 已限 EDITOR。 */
@RestController
@PreAuthorize("hasRole('EDITOR')")
@RequestMapping("/api/admin/forum")
@Validated
public class AdminForumController {
    private final AdminForumService adminForumService;

    public AdminForumController(AdminForumService adminForumService) {
        this.adminForumService = adminForumService;
    }

    // ---------- 版块 ----------

    @GetMapping("/boards")
    public Result<List<ForumAdministrationView.Board>> listBoards() {
        return Result.success(adminForumService.listBoards());
    }

    // ---------- 版块分类 ----------

    @GetMapping("/board-categories")
    public Result<List<ForumAdministrationView.BoardCategory>> listCategories() {
        return Result.success(adminForumService.listCategories());
    }

    @PostMapping("/board-categories")
    public Result<Long> createCategory(
            @Valid @RequestBody AdminForumDTO.BoardCategoryRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        return Result.success(adminForumService.createCategory(request, requireOperator(operator)));
    }

    @PostMapping("/board-categories/{id}/update")
    public Result<String> updateCategory(
            @PathVariable @Positive long id,
            @Valid @RequestBody AdminForumDTO.BoardCategoryRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        adminForumService.updateCategory(id, request, requireOperator(operator));
        return Result.success("分类已更新");
    }

    @PostMapping("/board-categories/{id}/delete")
    public Result<String> deleteCategory(
            @PathVariable @Positive long id,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        adminForumService.deleteCategory(id, requireOperator(operator));
        return Result.success("分类已删除，其下版块变为未分类");
    }

    @PostMapping("/boards")
    public Result<Long> createBoard(
            @Valid @RequestBody AdminForumDTO.BoardUpsertRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        return Result.success(adminForumService.createBoard(request, requireOperator(operator)));
    }

    @PostMapping("/boards/{id}/update")
    public Result<String> updateBoard(
            @PathVariable @Positive long id,
            @Valid @RequestBody AdminForumDTO.BoardUpsertRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        adminForumService.updateBoard(id, request, requireOperator(operator));
        return Result.success("版块更新成功");
    }

    // ---------- 帖子 ----------

    @GetMapping("/topics")
    public Result<PageResult<ForumAdministrationView.TopicItem>> listTopics(
            @RequestParam(required = false) @Size(max = 16) String status,
            @RequestParam(required = false) @Positive Long boardId,
            @RequestParam(required = false) @Size(max = 120) String keyword,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size
    ) {
        return Result.success(adminForumService.listTopics(status, boardId, keyword, page, size));
    }

    @PostMapping("/topics/{id}/review")
    public Result<String> reviewTopic(
            @PathVariable @Positive long id,
            @Valid @RequestBody AdminForumDTO.ReviewRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        adminForumService.review(id, request, requireOperator(operator));
        return Result.success("帖子审核状态更新成功");
    }

    @PostMapping("/topics/{id}/moderate")
    public Result<String> moderateTopic(
            @PathVariable @Positive long id,
            @Valid @RequestBody AdminForumDTO.ModerateRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        adminForumService.moderate(id, request, requireOperator(operator));
        return Result.success("帖子属性更新成功");
    }

    @PostMapping("/topics/{id}/hide")
    public Result<String> hideTopic(
            @PathVariable @Positive long id,
            @Valid @RequestBody AdminForumDTO.ReasonRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        adminForumService.hide(id, request.getReason(), requireOperator(operator));
        return Result.success("帖子已隐藏");
    }

    @PostMapping("/topics/{id}/restore")
    public Result<String> restoreTopic(
            @PathVariable @Positive long id,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        adminForumService.restore(id, requireOperator(operator));
        return Result.success("帖子已恢复");
    }

    @PostMapping("/topics/{id}/delete")
    public Result<String> deleteTopic(
            @PathVariable @Positive long id,
            @Valid @RequestBody AdminForumDTO.ReasonRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        adminForumService.delete(id, request.getReason(), requireOperator(operator));
        return Result.success("帖子已移入回收站");
    }

    // ---------- 回复 ----------

    @PostMapping("/replies/{id}/delete")
    public Result<String> deleteReply(
            @PathVariable @Positive long id,
            @Valid @RequestBody AdminForumDTO.ReasonRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        adminForumService.deleteReply(id, request.getReason(), requireOperator(operator));
        return Result.success("回复已删除");
    }

    private static long requireOperator(AuthenticatedUser operator) {
        if (operator == null || operator.getId() == null) {
            throw new BusinessException(401, "请先登录");
        }
        return operator.getId();
    }
}
