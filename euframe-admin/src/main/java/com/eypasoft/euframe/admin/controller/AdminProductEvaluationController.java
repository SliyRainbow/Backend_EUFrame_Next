package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.commerce.application.port.in.EvaluationModerationView;
import com.eypasoft.euframe.commerce.application.port.in.ModerateEvaluationUseCase;
import com.eypasoft.euframe.commerce.domain.EvaluationVisibility;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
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

import java.util.Locale;

/**
 * 商品评价的平台处置台：列出评价、组合筛选、屏蔽违规评价与解除屏蔽。
 *
 * <p>只依赖 commerce 契约的入站端口，不碰它的实现——admin 是 BFF（同 {@link AdminProductController}）。
 * 没有删除与修改端点：平台对评价只有屏蔽权，改写买家原话比删掉它更糟。
 * 评价是买家发的内容，处置与作品评论同级，编辑即可操作；商品、入驻、分类仍限管理员。</p>
 */
@RestController
@PreAuthorize("hasRole('EDITOR')")
@RequestMapping("/api/v1/admin/commerce/evaluations")
@Validated
public class AdminProductEvaluationController {

    /** 屏蔽理由的上限，与 {@code product_evaluation.hidden_reason} 列宽一致。 */
    private static final int HIDE_REASON_MAX_LENGTH = 200;

    private final ModerateEvaluationUseCase evaluations;

    public AdminProductEvaluationController(ModerateEvaluationUseCase evaluations) {
        this.evaluations = evaluations;
    }

    /**
     * @param visibility   all / visible / hidden
     * @param focus        all / negative / with_images
     * @param keyword      评价正文或商家回复关键词模糊匹配
     * @param productId    限定某件商品
     * @param authorUserId 限定某位买家
     */
    @GetMapping(produces = "application/json")
    public ApiData<PageResult<EvaluationModerationView>> list(
            @RequestParam(defaultValue = "all") @Size(max = 16) String visibility,
            @RequestParam(defaultValue = "all") @Size(max = 16) String focus,
            @RequestParam(required = false) @Size(max = 100) String keyword,
            @RequestParam(required = false) @Positive Long productId,
            @RequestParam(required = false) @Positive Long authorUserId,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size
    ) {
        EvaluationVisibility parsedVisibility = parseVisibility(visibility);
        ModerateEvaluationUseCase.ModerationFocus parsedFocus = parseFocus(focus);
        PageWindow window = new PageWindow(page - 1, size);
        String trimmedKeyword = keyword == null || keyword.isBlank() ? null : keyword.trim();
        if (parsedFocus == ModerateEvaluationUseCase.ModerationFocus.ALL
                && trimmedKeyword == null
                && productId == null
                && authorUserId == null) {
            return new ApiData<>(evaluations.list(parsedVisibility, window));
        }
        return new ApiData<>(evaluations.list(
                new ModerateEvaluationUseCase.Query(
                        parsedVisibility, parsedFocus, trimmedKeyword, productId, authorUserId
                ),
                window
        ));
    }

    @PostMapping(value = "/{evaluationId}/hide", produces = "application/json")
    public ApiData<EvaluationModerationView> hide(@PathVariable long evaluationId,
                                                 @Valid @RequestBody HideRequest request,
                                                 @AuthenticationPrincipal AuthenticatedUser operator) {
        return new ApiData<>(evaluations.hide(evaluationId, requireOperator(operator), request.reason()));
    }

    @PostMapping(value = "/{evaluationId}/unhide", produces = "application/json")
    public ApiData<EvaluationModerationView> unhide(@PathVariable long evaluationId) {
        return new ApiData<>(evaluations.unhide(evaluationId));
    }

    private static EvaluationVisibility parseVisibility(String raw) {
        try {
            return EvaluationVisibility.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            throw new BusinessException(400, "commerce.evaluation.invalid_filter", "筛选条件无效");
        }
    }

    private static ModerateEvaluationUseCase.ModerationFocus parseFocus(String raw) {
        try {
            return ModerateEvaluationUseCase.ModerationFocus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            throw new BusinessException(400, "commerce.evaluation.invalid_filter", "筛选条件无效");
        }
    }

    private static long requireOperator(AuthenticatedUser operator) {
        if (operator == null || operator.getId() == null) {
            throw new BusinessException(401, "commerce.evaluation.login_required", "请先登录");
        }
        return operator.getId();
    }

    record HideRequest(@NotBlank @Size(max = HIDE_REASON_MAX_LENGTH) String reason) { }
}
