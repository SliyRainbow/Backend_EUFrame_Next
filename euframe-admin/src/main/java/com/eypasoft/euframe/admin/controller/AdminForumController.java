package com.eypasoft.euframe.admin.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.security.access.prepost.PreAuthorize;

import com.eypasoft.euframe.admin.dto.AdminForumDTO;
import com.eypasoft.euframe.admin.service.AdminForumService;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.content.api.ForumImageCatalog;
import com.eypasoft.euframe.content.api.query.MediaAssetCatalogView;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;

/** 论坛管理端：版块 CRUD、帖子审核/处置/回收站、回复删除、举报处置。SecurityConfig 已限 EDITOR。 */
@RestController
@PreAuthorize("hasRole('EDITOR')")
@RequestMapping("/api/v1/admin/forum")
@Validated
public class AdminForumController {
    private final AdminForumService adminForumService;

    public AdminForumController(AdminForumService adminForumService) {
        this.adminForumService = adminForumService;
    }

    // ---------- 版块 ----------

    @GetMapping(value = "/boards", produces = "application/json")
    public ApiData<List<ForumAdministrationView.Board>> listBoards() {
        return new ApiData<>(adminForumService.listBoards());
    }

    // ---------- 版块分类 ----------

    @GetMapping(value = "/categories", produces = "application/json")
    public ApiData<List<ForumAdministrationView.BoardCategory>> listCategories() {
        return new ApiData<>(adminForumService.listCategories());
    }

    @PostMapping(value = "/categories", produces = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<ApiData<Long>> createCategory(
            @Valid @RequestBody AdminForumDTO.BoardCategoryRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        var categoryId = adminForumService.createCategory(request, AuthenticatedPrincipals.requireUserId(operator, "请先登录"));
        return ResponseEntity.created(URI.create("/api/v1/admin/forum/categories/" + categoryId))
                .body(new ApiData<>(categoryId));
    }

    @PutMapping(value = "/categories/{id}", produces = "application/json")
    public ApiData<String> updateCategory(
            @PathVariable @Positive long id,
            @Valid @RequestBody AdminForumDTO.BoardCategoryRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        adminForumService.updateCategory(id, request, AuthenticatedPrincipals.requireUserId(operator, "请先登录"));
        return new ApiData<>("分类已更新");
    }

    @DeleteMapping(value = "/categories/{id}", produces = "application/json")
    public ApiData<String> deleteCategory(
            @PathVariable @Positive long id,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        adminForumService.deleteCategory(id, AuthenticatedPrincipals.requireUserId(operator, "请先登录"));
        return new ApiData<>("分类已删除，其下版块变为未分类");
    }

    @PostMapping(value = "/boards", produces = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<ApiData<Long>> createBoard(
            @Valid @RequestBody AdminForumDTO.BoardUpsertRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        var boardId = adminForumService.createBoard(request, AuthenticatedPrincipals.requireUserId(operator, "请先登录"));
        return ResponseEntity.created(URI.create("/api/v1/admin/forum/boards/" + boardId))
                .body(new ApiData<>(boardId));
    }

    @PutMapping(value = "/boards/{id}", produces = "application/json")
    public ApiData<String> updateBoard(
            @PathVariable @Positive long id,
            @Valid @RequestBody AdminForumDTO.BoardUpsertRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        adminForumService.updateBoard(id, request, AuthenticatedPrincipals.requireUserId(operator, "请先登录"));
        return new ApiData<>("版块更新成功");
    }

    // ---------- 帖子 ----------

    @GetMapping(value = "/topics", produces = "application/json")
    public ApiData<PageResult<ForumAdministrationView.TopicItem>> listTopics(
            @RequestParam(required = false) @Size(max = 16) String status,
            @RequestParam(required = false) @Positive Long boardId,
            @RequestParam(required = false) @Size(max = 120) String keyword,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size
    ) {
        return new ApiData<>(adminForumService.listTopics(status, boardId, keyword, page, size));
    }

    @GetMapping(value = "/topics/{id}/history", produces = "application/json")
    public ApiData<PageResult<ForumAdministrationView.TopicEvent>> listTopicHistory(
            @PathVariable @Positive long id,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size
    ) {
        return new ApiData<>(adminForumService.listTopicHistory(id, page, size));
    }

    @PostMapping(value = "/topics/{id}/review", produces = "application/json")
    public ApiData<String> reviewTopic(
            @PathVariable @Positive long id,
            @Valid @RequestBody AdminForumDTO.ReviewRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        adminForumService.review(id, request, AuthenticatedPrincipals.requireUserId(operator, "请先登录"));
        return new ApiData<>("帖子审核状态更新成功");
    }

    @PostMapping(value = "/topics/{id}/moderate", produces = "application/json")
    public ApiData<String> moderateTopic(
            @PathVariable @Positive long id,
            @Valid @RequestBody AdminForumDTO.ModerateRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        adminForumService.moderate(id, request, AuthenticatedPrincipals.requireUserId(operator, "请先登录"));
        return new ApiData<>("帖子属性更新成功");
    }

    @PostMapping(value = "/topics/{id}/withdraw", produces = "application/json")
    public ApiData<String> withdrawTopic(
            @PathVariable @Positive long id,
            @Valid @RequestBody AdminForumDTO.TakeDownRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        adminForumService.takeDown(id, request.getReason(), AuthenticatedPrincipals.requireUserId(operator, "请先登录"));
        return new ApiData<>("帖子已下架退回");
    }

    @GetMapping(value = "/topics/{id}/media", produces = "application/json")
    public ApiData<MediaAssetCatalogView.Page> topicMedia(
            @PathVariable @Positive long id,
            @RequestParam(defaultValue = "SELF") ForumImageCatalog.Scope scope,
            @RequestParam(required = false) @Size(max = 100) String keyword,
            @RequestParam(required = false) @Size(max = 256) String cursor,
            @RequestParam(defaultValue = "30") @Min(1) @Max(100) int size,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        return new ApiData<>(adminForumService.topicMedia(id, AuthenticatedPrincipals.requireUserId(operator, "请先登录"), scope, keyword, cursor, size));
    }

    @PostMapping(value = "/topics/{id}/revise", produces = "application/json")
    public ApiData<String> reviseTopic(
            @PathVariable @Positive long id,
            @Valid @RequestBody AdminForumDTO.TopicRevisionRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        adminForumService.revise(id, request, AuthenticatedPrincipals.requireUserId(operator, "请先登录"));
        return new ApiData<>("帖子修订已保存");
    }

    @PostMapping(value = "/topics/{id}/restore", produces = "application/json")
    public ApiData<String> restoreTopic(
            @PathVariable @Positive long id,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        adminForumService.restore(id, AuthenticatedPrincipals.requireUserId(operator, "请先登录"));
        return new ApiData<>("帖子已恢复");
    }

    @PostMapping(value = "/topics/{id}/delete", produces = "application/json")
    public ApiData<String> deleteTopic(
            @PathVariable @Positive long id,
            @Valid @RequestBody AdminForumDTO.ReasonRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        adminForumService.delete(id, request.getReason(), AuthenticatedPrincipals.requireUserId(operator, "请先登录"));
        return new ApiData<>("帖子已移入回收站");
    }

    // ---------- 回复 ----------

    @GetMapping(value = "/replies", produces = "application/json")
    public ApiData<PageResult<ForumAdministrationView.ReplyItem>> listReplies(
            @RequestParam(defaultValue = "PUBLISHED") @Size(max = 16) String status,
            @RequestParam(required = false) @Positive Long topicId,
            @RequestParam(required = false) @Positive Long userId,
            @RequestParam(required = false) @Size(max = 120) String keyword,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size
    ) {
        return new ApiData<>(adminForumService.listReplies(status, topicId, userId, keyword, page, size));
    }

    @PostMapping(value = "/replies/{id}/highlight", produces = "application/json")
    public ApiData<String> highlightReply(
            @PathVariable @Positive long id,
            @Valid @RequestBody AdminForumDTO.HighlightReplyRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        boolean highlighted = Boolean.TRUE.equals(request.getHighlighted());
        adminForumService.highlightReply(id, highlighted, AuthenticatedPrincipals.requireUserId(operator, "请先登录"));
        return new ApiData<>(highlighted ? "已设为精彩回复" : "已取消精彩回复");
    }

    @PostMapping(value = "/replies/{id}/delete", produces = "application/json")
    public ApiData<String> deleteReply(
            @PathVariable @Positive long id,
            @Valid @RequestBody AdminForumDTO.ReasonRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        adminForumService.deleteReply(id, request.getReason(), AuthenticatedPrincipals.requireUserId(operator, "请先登录"));
        return new ApiData<>("回复已删除");
    }
}
