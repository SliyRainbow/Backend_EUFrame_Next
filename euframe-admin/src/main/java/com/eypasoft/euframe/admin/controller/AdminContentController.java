package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.admin.dto.AdminDTO;
import com.eypasoft.euframe.admin.service.AdminContentService;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.content.api.query.ContentAdministrationView;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.MediaKind;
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
@RequestMapping("/api/v1/admin/content")
@Validated
public class AdminContentController {
    private final AdminContentService adminContentService;

    public AdminContentController(AdminContentService adminContentService) {
        this.adminContentService = adminContentService;
    }

    @GetMapping(produces = "application/json")
    public ApiData<PageResult<ContentAdministrationView.Item>> getContentList(
            @RequestParam(required = false) ArticleType type,
            @RequestParam(required = false) ArticleStatus status,
            @RequestParam(required = false) @Size(max = 100) String keyword,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "10") @Min(1) @Max(100) int size
    ) {
        return new ApiData<>(
                type == null
                        ? adminContentService.getContentList(status, keyword, page, size)
                        : adminContentService.getContentList(type, status, keyword, page, size)
        );
    }

    /** 待审队列：新投稿与已发布作品的修订稿排在一起，先提交的在前，支持按品类与送审性质细筛 */
    @GetMapping(value = "/reviews", produces = "application/json")
    public ApiData<PageResult<ContentAdministrationView.QueueItem>> getReviewQueue(
            @RequestParam(required = false) ArticleType type,
            @RequestParam(required = false) ContentAdministrationView.ReviewSubject subject,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "10") @Min(1) @Max(100) int size
    ) {
        return new ApiData<>(adminContentService.getReviewQueue(type, subject, page, size));
    }

    @GetMapping(value = "/{id}/review", produces = "application/json")
    public ApiData<ContentAdministrationView.ReviewDetail> getReviewDetail(@PathVariable @Positive long id) {
        return adminContentService.getReviewDetail(id).map(ApiData::new)
                .orElseThrow(() -> new BusinessException(404, "稿件不存在或已删除"));
    }

    /** 审核台按章加载小说正文 */
    @GetMapping(value = "/{id}/chapters/{chapterId}", produces = "application/json")
    public ApiData<ContentAdministrationView.ReviewChapter> getReviewChapter(
            @PathVariable @Positive long id, @PathVariable @Positive long chapterId
    ) {
        return adminContentService.getReviewChapter(id, chapterId).map(ApiData::new)
                .orElseThrow(() -> new BusinessException(404, "章节不存在或作品已删除"));
    }

    /** 审核台批量按章加载小说正文（单次最多 20 章，按目录顺序返回） */
    @GetMapping(value = "/{id}/chapters", produces = "application/json")
    public ApiData<List<ContentAdministrationView.ReviewChapter>> getReviewChapters(
            @PathVariable @Positive long id,
            @RequestParam @NotEmpty @Size(max = 20, message = "单次最多加载 20 个章节") List<@NotNull @Positive Long> ids
    ) {
        return new ApiData<>(adminContentService.getReviewChapters(id, ids));
    }

    /**
     * 审核员修订稿件时的受控媒体库游标分页检索。
     *
     * <p>仅可读取该稿件原作者的作品级素材（{@code AUTHOR}）或当前审核员本人的工作媒体库（{@code SELF}），
     * 不接受任意用户标识，杜绝遍历无关用户私有资产。</p>
     */
    @GetMapping(value = "/{id}/media", produces = "application/json")
    public ApiData<ContentAdministrationView.ReviewMediaLibraryPage> getReviewMedia(
            @PathVariable @Positive long id,
            @RequestParam(defaultValue = "AUTHOR") ContentAdministrationView.ReviewMediaScope scope,
            @RequestParam(required = false) @Size(max = 8) List<@NotNull MediaKind> kind,
            @RequestParam(required = false) @Size(max = 100) String keyword,
            @RequestParam(required = false) @Size(max = 256) String cursor,
            @RequestParam(defaultValue = "30") @Min(1) @Max(100) int size,
            @AuthenticationPrincipal AuthenticatedUser reviewer
    ) {
        if (reviewer == null || reviewer.getId() == null) throw new BusinessException(401, "请先登录");
        return adminContentService.getReviewMediaLibrary(id, reviewer.getId(), scope, kind, keyword, cursor, size)
                .map(ApiData::new)
                .orElseThrow(() -> new BusinessException(404, "稿件不存在或已删除"));
    }

    @PostMapping(value = "/{id}/review", produces = "application/json")
    public ApiData<String> reviewContent(
            @PathVariable @Positive long id,
            @Valid @RequestBody AdminDTO.ReviewRequest request,
            @AuthenticationPrincipal AuthenticatedUser reviewer
    ) {
        if (reviewer == null || reviewer.getId() == null) throw new BusinessException(401, "请先登录");
        adminContentService.review(id, request, reviewer.getId());
        return new ApiData<>("内容审核状态更新成功");
    }

    @PostMapping(value = "/{id}/withdraw", produces = "application/json")
    public ApiData<String> takeDown(
            @PathVariable @Positive long id,
            @Valid @RequestBody AdminDTO.ContentActionRequest request,
            @AuthenticationPrincipal AuthenticatedUser reviewer
    ) {
        if (reviewer == null || reviewer.getId() == null) throw new BusinessException(401, "请先登录");
        adminContentService.takeDown(id, request, reviewer.getId());
        return new ApiData<>("作品已下架并退回作者");
    }

    @PostMapping(value = "/{id}/delete", produces = "application/json")
    public ApiData<String> delete(
            @PathVariable @Positive long id,
            @Valid @RequestBody AdminDTO.ContentActionRequest request,
            @AuthenticationPrincipal AuthenticatedUser reviewer
    ) {
        if (reviewer == null || reviewer.getId() == null) throw new BusinessException(401, "请先登录");
        adminContentService.delete(id, request, reviewer.getId());
        return new ApiData<>("作品已删除");
    }

    @PostMapping(value = "/{id}/revision", produces = "application/json")
    public ApiData<Long> reviseContent(
            @PathVariable @Positive long id,
            @Valid @RequestBody AdminDTO.ReviewRevisionRequest request,
            @AuthenticationPrincipal AuthenticatedUser reviewer
    ) {
        if (reviewer == null || reviewer.getId() == null) throw new BusinessException(401, "请先登录");
        return new ApiData<>(adminContentService.revise(id, request, reviewer.getId()));
    }
}
