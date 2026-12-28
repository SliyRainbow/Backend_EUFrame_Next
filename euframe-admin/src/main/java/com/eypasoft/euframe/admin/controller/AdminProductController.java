package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.commerce.application.port.in.AdministerProductUseCase;
import com.eypasoft.euframe.commerce.application.port.in.ProductView;
import com.eypasoft.euframe.commerce.domain.ProductStatus;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import java.util.Locale;

/**
 * 商品的平台处置台：审核、驳回、强制下架、修改、删除。
 *
 * <p>只依赖 commerce 的入站端口，不碰它的实现——admin 是 BFF。</p>
 *
 * <p><strong>本控制器的每个端点都与上架审核开关无关。</strong>
 * {@code mall_policy.requireProductReview} 关闭后，商户提交的商品直接上架、
 * 不再经过 {@code /approve}，但 {@code /suspend}、{@code PUT}、{@code DELETE}
 * 照常可用。运营关掉审核是为了省事，不是为了交出事后处置权。</p>
 */
@RestController
@PreAuthorize("hasRole('ADMIN')")
@RequestMapping("/api/v1/admin/commerce/products")
@Validated
public class AdminProductController {

    private final AdministerProductUseCase products;

    public AdminProductController(AdministerProductUseCase products) {
        this.products = products;
    }

    @GetMapping(produces = "application/json")
    public ApiData<PageResult<ProductView>> list(
            @RequestParam(defaultValue = "IN_REVIEW") @Size(max = 16) String status,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size
    ) {
        // 页码对外 1 起、对内 0 起，与站内其它后台列表保持一致。
        return new ApiData<>(products.list(parseStatus(status), new PageWindow(page - 1, size)));
    }

    @GetMapping(value = "/{productId}", produces = "application/json")
    public ApiData<ProductView> get(@PathVariable long productId) {
        return new ApiData<>(products.get(productId));
    }

    @PostMapping(value = "/{productId}/approve", produces = "application/json")
    public ApiData<ProductView> approve(@PathVariable long productId,
                                       @Valid @RequestBody(required = false) NoteRequest request,
                                       @AuthenticationPrincipal AuthenticatedUser admin) {
        return new ApiData<>(products.approve(productId, AuthenticatedPrincipals.requireUserId(admin, "commerce.product.login_required", "请先登录"),
                request == null ? null : request.note()));
    }

    @PostMapping(value = "/{productId}/reject", produces = "application/json")
    public ApiData<ProductView> reject(@PathVariable long productId,
                                      @Valid @RequestBody ReasonRequest request,
                                      @AuthenticationPrincipal AuthenticatedUser admin) {
        return new ApiData<>(products.reject(productId,
                AuthenticatedPrincipals.requireUserId(admin, "commerce.product.login_required", "请先登录"), request.reason()));
    }

    /** 强制下架。与商户自行下架不同，商户不能自行撤销。 */
    @PostMapping(value = "/{productId}/suspend", produces = "application/json")
    public ApiData<ProductView> suspend(@PathVariable long productId,
                                       @Valid @RequestBody ReasonRequest request,
                                       @AuthenticationPrincipal AuthenticatedUser admin) {
        return new ApiData<>(products.suspend(productId,
                AuthenticatedPrincipals.requireUserId(admin, "commerce.product.login_required", "请先登录"), request.reason()));
    }

    /** 解除强制下架，退回商户草稿，由商户重新提交。 */
    @PostMapping(value = "/{productId}/reinstate", produces = "application/json")
    public ApiData<ProductView> reinstate(@PathVariable long productId,
                                         @Valid @RequestBody(required = false) NoteRequest request,
                                         @AuthenticationPrincipal AuthenticatedUser admin) {
        return new ApiData<>(products.reinstate(productId, AuthenticatedPrincipals.requireUserId(admin, "commerce.product.login_required", "请先登录"),
                request == null ? null : request.note()));
    }

    /** 管理员修改商品内容。权威操作：不改变状态、不触发重新审核。 */
    @PutMapping(value = "/{productId}", produces = "application/json")
    public ApiData<ProductView> edit(@PathVariable long productId,
                                    @Valid @RequestBody EditProductRequest request,
                                    @AuthenticationPrincipal AuthenticatedUser admin) {
        return new ApiData<>(products.edit(productId,
                AuthenticatedPrincipals.requireUserId(admin, "commerce.product.login_required", "请先登录"), request.title(), request.subtitle(),
                request.description(), request.coverUrl(), request.categoryId()));
    }

    @DeleteMapping("/{productId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long productId) {
        products.delete(productId);
    }

    private static ProductStatus parseStatus(String status) {
        try {
            return ProductStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            throw new BusinessException(400, "commerce.product.invalid_status", "商品状态无效");
        }
    }
    record NoteRequest(@Size(max = 500) String note) { }

    record ReasonRequest(@NotBlank @Size(max = 500) String reason) { }

    record EditProductRequest(
            @NotBlank @Size(max = 120) String title,
            @Size(max = 200) String subtitle,
            @Size(max = 300000) String description,
            @Size(max = 500) String coverUrl,
            Long categoryId
    ) { }
}
