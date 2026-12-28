package com.eypasoft.euframe.commerce.product.adapter.in.web;

import com.eypasoft.euframe.commerce.application.port.in.ProductView;
import com.eypasoft.euframe.commerce.domain.ProductStatus;
import com.eypasoft.euframe.commerce.product.adapter.in.web.dto.ProductResponse;
import com.eypasoft.euframe.commerce.product.application.MerchantProductService;
import com.eypasoft.euframe.commerce.product.domain.Product;
import com.eypasoft.euframe.commerce.product.domain.ProductListing;
import com.eypasoft.euframe.commerce.product.domain.ProductMedia;
import com.eypasoft.euframe.commerce.product.domain.ProductSku;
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
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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

import java.math.BigDecimal;
import java.net.URI;
import java.util.List;
import java.util.Locale;

/**
 * 商户商品管理入站控制器。
 *
 * <p>商品归属严格由当前认证用户的商户身份解析，不接受客户端声明 {@code merchantId}；
 * 平台审核与违规处置端点独立位于 {@code /api/v1/admin/commerce}。</p>
 */
@RestController
@RequestMapping("/api/v1/commerce/merchant/products")
@Validated
public class MerchantProductController {

    private final MerchantProductService productService;

    public MerchantProductController(MerchantProductService productService) {
        this.productService = productService;
    }

    @GetMapping(produces = "application/json")
    public ApiData<PageResult<ProductResponse>> listMine(
            @RequestParam(required = false) @Size(max = 16) String status,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        PageResult<ProductView> result = productService.listMine(
                AuthenticatedPrincipals.requireUserId(user, "commerce.product.login_required", "请先登录"), parseStatus(status), new PageWindow(page - 1, size));
        return new ApiData<>(result.map(ProductResponse::ofMerchant));
    }

    @GetMapping(value = "/{productId}", produces = "application/json")
    public ApiData<ProductResponse> getMine(@PathVariable long productId,
                                           @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(ProductResponse.ofMerchant(
                productService.getMine(productId, AuthenticatedPrincipals.requireUserId(user, "commerce.product.login_required", "请先登录"))));
    }

    @PostMapping(produces = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<ApiData<ProductResponse>> create(@Valid @RequestBody ProductListingRequest request,
                                          @AuthenticationPrincipal AuthenticatedUser user) {
        var product = ProductResponse.ofMerchant(productService.createDraft(
                AuthenticatedPrincipals.requireUserId(user, "commerce.product.login_required", "请先登录"), request.toListing(), request.toMedia()));
        return ResponseEntity.created(URI.create("/api/v1/commerce/merchant/products/" + product.id()))
                .body(new ApiData<>(product));
    }

    @PutMapping(value = "/{productId}", produces = "application/json")
    public ApiData<ProductResponse> update(@PathVariable long productId,
                                          @Valid @RequestBody ProductListingRequest request,
                                          @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(ProductResponse.ofMerchant(productService.editListing(
                productId, AuthenticatedPrincipals.requireUserId(user, "commerce.product.login_required", "请先登录"), request.toListing(), request.toMedia())));
    }

    /** 一体化新建商品（含完整规格集合及可选立即上架）。 */
    @PostMapping(value = "/workspace", produces = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<ApiData<ProductResponse>> createWorkspace(@Valid @RequestBody ProductWorkspaceRequest request,
                                                   @AuthenticationPrincipal AuthenticatedUser user) {
        var product = ProductResponse.ofMerchant(productService.createWorkspace(
                AuthenticatedPrincipals.requireUserId(user, "commerce.product.login_required", "请先登录"),
                request.toListing(),
                request.toMedia(),
                request.toSkuCommands(),
                Boolean.TRUE.equals(request.submit())));
        return ResponseEntity.created(URI.create("/api/v1/commerce/merchant/products/" + product.id()))
                .body(new ApiData<>(product));
    }

    /** 一体化更新商品（含完整规格集合及可选立即上架）。 */
    @PutMapping(value = "/{productId}/workspace", produces = "application/json")
    public ApiData<ProductResponse> updateWorkspace(@PathVariable long productId,
                                                   @Valid @RequestBody ProductWorkspaceRequest request,
                                                   @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(ProductResponse.ofMerchant(productService.updateWorkspace(
                productId,
                AuthenticatedPrincipals.requireUserId(user, "commerce.product.login_required", "请先登录"),
                request.toListing(),
                request.toMedia(),
                request.toSkuCommands(),
                Boolean.TRUE.equals(request.submit()))));
    }

    /** 物理删除非在售且无在途交易的本店商品。 */
    @DeleteMapping("/{productId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteMine(@PathVariable long productId,
                                   @AuthenticationPrincipal AuthenticatedUser user) {
        productService.deleteMine(productId, AuthenticatedPrincipals.requireUserId(user, "commerce.product.login_required", "请先登录"));
    }

    /** 发起商品上架；进入待审或直接在售由站点审核策略决定。 */
    @PostMapping(value = "/{productId}/submit", produces = "application/json")
    public ApiData<ProductResponse> submit(@PathVariable long productId,
                                          @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(ProductResponse.ofMerchant(
                productService.submitForListing(productId, AuthenticatedPrincipals.requireUserId(user, "commerce.product.login_required", "请先登录"))));
    }

    /** 商户主动下架商品。 */
    @PostMapping(value = "/{productId}/delist", produces = "application/json")
    public ApiData<ProductResponse> delist(@PathVariable long productId,
                                          @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(ProductResponse.ofMerchant(
                productService.delist(productId, AuthenticatedPrincipals.requireUserId(user, "commerce.product.login_required", "请先登录"))));
    }

    /** 新增或修改单条规格（{@code skuId} 为空表示新增）。 */
    @PutMapping(value = "/{productId}/skus", produces = "application/json")
    public ApiData<ProductResponse> saveSku(@PathVariable long productId,
                                           @Valid @RequestBody SkuRequest request,
                                           @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(ProductResponse.ofMerchant(
                productService.saveSku(productId,
                        AuthenticatedPrincipals.requireUserId(user, "commerce.product.login_required", "请先登录"), request.toCommand())));
    }

    @PostMapping(value = "/{productId}/skus/{skuId}/active", produces = "application/json")
    public ApiData<ProductResponse> changeSkuActive(@PathVariable long productId,
                                                   @PathVariable long skuId,
                                                   @RequestParam boolean active,
                                                   @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(ProductResponse.ofMerchant(
                productService.changeSkuActive(productId,
                        AuthenticatedPrincipals.requireUserId(user, "commerce.product.login_required", "请先登录"), skuId, active)));
    }

    @DeleteMapping(value = "/{productId}/skus/{skuId}", produces = "application/json")
    public ApiData<ProductResponse> removeSku(@PathVariable long productId,
                                             @PathVariable long skuId,
                                             @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(ProductResponse.ofMerchant(
                productService.removeSku(productId, AuthenticatedPrincipals.requireUserId(user, "commerce.product.login_required", "请先登录"), skuId)));
    }

    private static ProductStatus parseStatus(String status) {
        if (status == null || status.isBlank()) return null;
        try {
            return ProductStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            throw new BusinessException(400, "commerce.product.invalid_status", "商品状态无效");
        }
    }
    record ProductListingRequest(
            @NotBlank @Size(max = ProductListing.TITLE_MAX_LENGTH) String title,
            @Size(max = ProductListing.SUBTITLE_MAX_LENGTH) String subtitle,
            @Size(max = ProductListing.DESCRIPTION_MAX_LENGTH) String description,
            @Size(max = ProductListing.COVER_URL_MAX_LENGTH) String coverUrl,
            @Size(max = ProductMedia.VIDEO_URL_MAX_LENGTH) String videoUrl,
            Long categoryId,
            @Size(max = ProductMedia.MAX_IMAGES) List<@Size(max = ProductMedia.IMAGE_URL_MAX_LENGTH) String> imageUrls,
            @Size(max = ProductMedia.MAX_ATTRIBUTES) @Valid List<AttributeRequest> attributes
    ) {
        ProductListing toListing() {
            return new ProductListing(title, subtitle, description, coverUrl, categoryId);
        }

        ProductMedia toMedia() {
            return new ProductMedia(
                    videoUrl,
                    imageUrls == null ? List.of() : imageUrls,
                    attributes == null ? List.of()
                            : attributes.stream().map(AttributeRequest::toAttribute).toList());
        }
    }

    record ProductWorkspaceRequest(
            @NotBlank @Size(max = ProductListing.TITLE_MAX_LENGTH) String title,
            @Size(max = ProductListing.SUBTITLE_MAX_LENGTH) String subtitle,
            @Size(max = ProductListing.DESCRIPTION_MAX_LENGTH) String description,
            @Size(max = ProductListing.COVER_URL_MAX_LENGTH) String coverUrl,
            @Size(max = ProductMedia.VIDEO_URL_MAX_LENGTH) String videoUrl,
            Long categoryId,
            @Size(max = ProductMedia.MAX_IMAGES) List<@Size(max = ProductMedia.IMAGE_URL_MAX_LENGTH) String> imageUrls,
            @Size(max = ProductMedia.MAX_ATTRIBUTES) @Valid List<AttributeRequest> attributes,
            @Size(max = Product.MAX_SKUS) @Valid List<WorkspaceSkuRequest> skus,
            Boolean submit
    ) {
        ProductListing toListing() {
            return new ProductListing(title, subtitle, description, coverUrl, categoryId);
        }

        ProductMedia toMedia() {
            return new ProductMedia(
                    videoUrl,
                    imageUrls == null ? List.of() : imageUrls,
                    attributes == null ? List.of()
                            : attributes.stream().map(AttributeRequest::toAttribute).toList());
        }

        List<MerchantProductService.WorkspaceSkuCommand> toSkuCommands() {
            if (skus == null || skus.isEmpty()) return List.of();
            return skus.stream().map(WorkspaceSkuRequest::toCommand).toList();
        }
    }

    record AttributeRequest(
            @NotBlank @Size(max = ProductMedia.ATTRIBUTE_NAME_MAX_LENGTH) String name,
            @NotBlank @Size(max = ProductMedia.ATTRIBUTE_VALUE_MAX_LENGTH) String value
    ) {
        ProductMedia.ProductAttribute toAttribute() {
            return new ProductMedia.ProductAttribute(name, value);
        }
    }

    record SkuRequest(
            Long skuId,
            @Size(max = ProductSku.SKU_CODE_MAX_LENGTH) String skuCode,
            @NotBlank @Size(max = ProductSku.DISPLAY_NAME_MAX_LENGTH) String displayName,
            BigDecimal priceAmount,
            Long pricePoints,
            BigDecimal originalAmount,
            @PositiveOrZero Integer stockQuantity,
            @PositiveOrZero int position,
            @Size(max = ProductSku.IMAGE_URL_MAX_LENGTH) String imageUrl
    ) {
        MerchantProductService.SkuCommand toCommand() {
            return new MerchantProductService.SkuCommand(skuId, skuCode, displayName, priceAmount,
                    pricePoints, originalAmount, stockQuantity, position, imageUrl);
        }
    }

    record WorkspaceSkuRequest(
            Long skuId,
            @Size(max = ProductSku.SKU_CODE_MAX_LENGTH) String skuCode,
            @NotBlank @Size(max = ProductSku.DISPLAY_NAME_MAX_LENGTH) String displayName,
            BigDecimal priceAmount,
            Long pricePoints,
            BigDecimal originalAmount,
            @PositiveOrZero Integer stockQuantity,
            @Size(max = ProductSku.IMAGE_URL_MAX_LENGTH) String imageUrl,
            Boolean active
    ) {
        MerchantProductService.WorkspaceSkuCommand toCommand() {
            return new MerchantProductService.WorkspaceSkuCommand(
                    skuId,
                    skuCode,
                    displayName,
                    priceAmount,
                    pricePoints,
                    originalAmount,
                    stockQuantity,
                    imageUrl,
                    active == null || active);
        }
    }
}
