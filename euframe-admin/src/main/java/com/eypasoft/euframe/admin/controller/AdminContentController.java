package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.admin.dto.AdminDTO;
import com.eypasoft.euframe.admin.service.AdminContentService;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.content.application.query.ContentAdministrationView;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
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

/**
 * 内容审核与管理：待审队列（新投稿与修订稿）、审核、下架退回、删除、审核员修订。编辑即可操作。
 *
 * <p>只依赖 content 的入站端口——admin 是 BFF。</p>
 */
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
            @RequestParam(required = false) ArticleType type,
            @RequestParam(required = false) ArticleStatus status,
            @RequestParam(required = false) @Size(max = 100) String keyword,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "10") @Min(1) @Max(100) int size
    ) {
        return Result.success(
                type == null
                        ? adminContentService.getContentList(status, keyword, page, size)
                        : adminContentService.getContentList(type, status, keyword, page, size)
        );
    }

    /** 待审队列：新投稿与已发布作品的修订稿排在一起，先提交的在前 */
    @GetMapping("/pending")
    public Result<PageResult<ContentAdministrationView.QueueItem>> getReviewQueue(
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "10") @Min(1) @Max(100) int size
    ) {
        return Result.success(adminContentService.getReviewQueue(page, size));
    }

    @GetMapping("/{id}/review-detail")
    public Result<ContentAdministrationView.ReviewDetail> getReviewDetail(@PathVariable @Positive long id) {
        return adminContentService.getReviewDetail(id).map(Result::success)
                .orElseGet(() -> Result.error(404, "稿件不存在或已删除"));
    }

    /** 审核台按章加载小说正文 */
    @GetMapping("/{id}/chapters/{chapterId}")
    public Result<ContentAdministrationView.ReviewChapter> getReviewChapter(
            @PathVariable @Positive long id, @PathVariable @Positive long chapterId
    ) {
        return adminContentService.getReviewChapter(id, chapterId).map(Result::success)
                .orElseGet(() -> Result.error(404, "章节不存在或作品已删除"));
    }

    /** 审核台批量按章加载小说正文（单次最多 20 章，按目录顺序返回） */
    @GetMapping("/{id}/chapters")
    public Result<List<ContentAdministrationView.ReviewChapter>> getReviewChapters(
            @PathVariable @Positive long id,
            @RequestParam @NotEmpty @Size(max = 20, message = "单次最多加载 20 个章节") List<@NotNull @Positive Long> ids
    ) {
        return Result.success(adminContentService.getReviewChapters(id, ids));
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

    @PostMapping("/{id}/take-down")
    public Result<String> takeDown(
            @PathVariable @Positive long id,
            @Valid @RequestBody AdminDTO.ContentActionRequest request,
            @AuthenticationPrincipal AuthenticatedUser reviewer
    ) {
        if (reviewer == null || reviewer.getId() == null) return Result.error(401, "请先登录");
        adminContentService.takeDown(id, request, reviewer.getId());
        return Result.success("作品已下架并退回作者");
    }

    @PostMapping("/{id}/delete")
    public Result<String> delete(
            @PathVariable @Positive long id,
            @Valid @RequestBody AdminDTO.ContentActionRequest request,
            @AuthenticationPrincipal AuthenticatedUser reviewer
    ) {
        if (reviewer == null || reviewer.getId() == null) return Result.error(401, "请先登录");
        adminContentService.delete(id, request, reviewer.getId());
        return Result.success("作品已删除");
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
