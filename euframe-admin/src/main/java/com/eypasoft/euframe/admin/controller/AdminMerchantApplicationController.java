package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.commerce.application.port.in.MerchantApplicationView;
import com.eypasoft.euframe.commerce.application.port.in.ReviewMerchantApplicationUseCase;
import com.eypasoft.euframe.commerce.domain.MerchantApplicationStatus;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.response.ApiData;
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
 * 商户入驻审核台。
 *
 * <p>只依赖 commerce 的入站端口，不碰它的实现——admin 是 BFF，
 * 换 commerce 的持久化技术不该波及后台。</p>
 *
 * <p>审核会开出商户、赋予经营能力，属于授权类操作，因此限 ADMIN 而非 EDITOR。
 * 方法级 {@code @PreAuthorize} 与 SecurityConfig 的 URL 规则是双保险：
 * URL matcher 顺序一旦调整，注解仍然成立。</p>
 */
@RestController
@PreAuthorize("hasRole('ADMIN')")
@RequestMapping("/api/v1/admin/commerce/merchants/applications")
@Validated
public class AdminMerchantApplicationController {

    private final ReviewMerchantApplicationUseCase review;

    public AdminMerchantApplicationController(ReviewMerchantApplicationUseCase review) {
        this.review = review;
    }

    @GetMapping(produces = "application/json")
    public ApiData<PageResult<MerchantApplicationView>> list(
            @RequestParam(defaultValue = "PENDING") @Size(max = 16) String status,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size
    ) {
        // 页码对外 1 起、对内 0 起，与站内其它后台列表保持一致。
        return new ApiData<>(review.list(parseStatus(status), new PageWindow(page - 1, size)));
    }

    @GetMapping(value = "/{applicationId}", produces = "application/json")
    public ApiData<MerchantApplicationView> get(@PathVariable long applicationId) {
        return new ApiData<>(review.get(applicationId));
    }

    @PostMapping(value = "/{applicationId}/approve", produces = "application/json")
    public ApiData<MerchantApplicationView> approve(
            @PathVariable long applicationId,
            @Valid @RequestBody(required = false) ApproveRequest request,
            @AuthenticationPrincipal AuthenticatedUser reviewer
    ) {
        return new ApiData<>(review.approve(applicationId, requireReviewer(reviewer),
                request == null ? null : request.note()));
    }

    @PostMapping(value = "/{applicationId}/reject", produces = "application/json")
    public ApiData<MerchantApplicationView> reject(
            @PathVariable long applicationId,
            @Valid @RequestBody RejectRequest request,
            @AuthenticationPrincipal AuthenticatedUser reviewer
    ) {
        return new ApiData<>(review.reject(applicationId, requireReviewer(reviewer), request.reason()));
    }

    private static MerchantApplicationStatus parseStatus(String status) {
        try {
            return MerchantApplicationStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            throw new BusinessException(400, "commerce.merchant.invalid_status", "入驻申请状态无效");
        }
    }

    private static long requireReviewer(AuthenticatedUser reviewer) {
        if (reviewer == null || reviewer.getId() == null) {
            throw new BusinessException(401, "commerce.merchant.login_required", "请先登录");
        }
        return reviewer.getId();
    }

    record ApproveRequest(@Size(max = 500) String note) { }

    record RejectRequest(@NotBlank @Size(max = 500) String reason) { }
}
