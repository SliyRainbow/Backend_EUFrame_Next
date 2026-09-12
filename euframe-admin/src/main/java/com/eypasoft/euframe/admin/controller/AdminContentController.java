package com.eypasoft.euframe.admin.controller;

import org.springframework.security.access.prepost.PreAuthorize;

import com.eypasoft.euframe.admin.dto.AdminDTO;
import com.eypasoft.euframe.admin.service.AdminContentService;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.content.application.query.ContentAdministrationView;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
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

@RestController
@PreAuthorize("hasRole('EDITOR')")
@RequestMapping("/api/admin/content")
@Validated
public class AdminContentController {
    private final AdminContentService adminContentService;

    public AdminContentController(AdminContentService adminContentService) {
        this.adminContentService = adminContentService;
    }

    @GetMapping("/list")
    public Result<PageResult<ContentAdministrationView.Item>> getContentList(
            @RequestParam(required = false) ArticleStatus status,
            @RequestParam(required = false) @Size(max = 100) String keyword,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "10") @Min(1) @Max(100) int size
    ) {
        return Result.success(adminContentService.getContentList(status, keyword, page, size));
    }

    @GetMapping("/pending")
    public Result<PageResult<ContentAdministrationView.Item>> getPendingContent(
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "10") @Min(1) @Max(100) int size
    ) {
        return Result.success(adminContentService.getPendingContent(page, size));
    }

    @GetMapping("/{id}/review-detail")
    public Result<ContentAdministrationView.ReviewDetail> getReviewDetail(@PathVariable @Positive long id) {
        return adminContentService.getReviewDetail(id).map(Result::success)
                .orElseGet(() -> Result.error(404, "稿件不存在或已删除"));
    }

    @PostMapping("/{id}/review")
    public Result<String> reviewContent(
            @PathVariable @Positive long id,
            @Valid @RequestBody AdminDTO.ReviewRequest request,
            @AuthenticationPrincipal AuthenticatedUser reviewer
    ) {
        if (reviewer == null || reviewer.getId() == null) return Result.error(401, "请先登录");
        adminContentService.review(id, request, reviewer.getId());
        return Result.success("内容审核状态更新成功");
    }

    @PostMapping("/{id}/revision")
    public Result<Long> reviseContent(
            @PathVariable @Positive long id,
            @Valid @RequestBody AdminDTO.ReviewRevisionRequest request,
            @AuthenticationPrincipal AuthenticatedUser reviewer
    ) {
        if (reviewer == null || reviewer.getId() == null) return Result.error(401, "请先登录");
        return Result.success(adminContentService.revise(id, request, reviewer.getId()));
    }
}
