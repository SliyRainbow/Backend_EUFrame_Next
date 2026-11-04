package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.commerce.application.port.in.EvaluationModerationView;
import com.eypasoft.euframe.commerce.application.port.in.ModerateEvaluationUseCase;
import com.eypasoft.euframe.commerce.domain.EvaluationVisibility;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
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
 * 商品评价的平台处置台：列出评价、屏蔽违规评价、解除屏蔽。
 *
 * <p>只依赖 commerce 契约的入站端口，不碰它的实现——admin 是 BFF（同 {@link AdminProductController}）。
 * 没有删除与修改端点：平台对评价只有屏蔽权，改写买家原话比删掉它更糟。
 * 评价是买家发的内容，处置与作品评论同级，编辑即可操作；商品、入驻、分类仍限管理员。</p>
 */
@RestController
@PreAuthorize("hasRole('EDITOR')")
@RequestMapping("/api/admin/commerce/evaluations")
@Validated
public class AdminProductEvaluationController {

    /** 屏蔽理由的上限，与 {@code product_evaluation.hidden_reason} 列宽一致。 */
    private static final int HIDE_REASON_MAX_LENGTH = 200;

    private final ModerateEvaluationUseCase evaluations;

    public AdminProductEvaluationController(ModerateEvaluationUseCase evaluations) {
        this.evaluations = evaluations;
    }

    /**
     * @param visibility all / visible / hidden
     */
    @GetMapping
    public Result<PageResult<EvaluationModerationView>> list(
            @RequestParam(defaultValue = "all") @Size(max = 16) String visibility,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size
    ) {
        // 页码对外 1 起、对内 0 起，与站内其它后台列表保持一致。
        return Result.success(evaluations.list(parseVisibility(visibility), new PageWindow(page - 1, size)));
    }

    @PostMapping("/{evaluationId}/hide")
    public Result<EvaluationModerationView> hide(@PathVariable long evaluationId,
                                                 @Valid @RequestBody HideRequest request,
                                                 @AuthenticationPrincipal AuthenticatedUser operator) {
        return Result.success(evaluations.hide(evaluationId, requireOperator(operator), request.reason()));
    }

    @PostMapping("/{evaluationId}/unhide")
    public Result<EvaluationModerationView> unhide(@PathVariable long evaluationId) {
        return Result.success(evaluations.unhide(evaluationId));
    }

    private static EvaluationVisibility parseVisibility(String raw) {
        try {
            return EvaluationVisibility.valueOf(raw.trim().toUpperCase(Locale.ROOT));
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
