package com.eypasoft.euframe.commerce.product.adapter.in.web;

import com.eypasoft.euframe.commerce.application.port.in.ProductView;
import com.eypasoft.euframe.commerce.domain.ProductStatus;
import com.eypasoft.euframe.commerce.product.adapter.in.web.dto.ProductResponse;
import com.eypasoft.euframe.commerce.product.application.MerchantProductService;
import com.eypasoft.euframe.commerce.product.domain.ProductListing;
import com.eypasoft.euframe.commerce.product.domain.ProductMedia;
import com.eypasoft.euframe.commerce.product.domain.ProductSku;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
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
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;

/**
 * 商户经营自家商品的入口。
 *
 * <p>所有方法都不接受 {@code merchantId} 入参——商品归属由登录者的商户身份决定。
 * 让前端传商户 id 就等于把归属交给调用方声明，随后任何一处漏校验都是越权。</p>
 *
 * <p>平台处置（驳回、强制下架、删除）不在这里，它们在 {@code /api/admin/commerce} 下，
 * 由方法级鉴权把关。两侧混在一个控制器里，URL 前缀就无法再承担第一道权限边界。</p>
 */
@RestController
@RequestMapping("/api/commerce/merchant/products")
@Validated
public class MerchantProductController {

    private final MerchantProductService productService;

    public MerchantProductController(MerchantProductService productService) {
        this.productService = productService;
    }

    @GetMapping
    public Result<PageResult<ProductResponse>> listMine(
            @RequestParam(required = false) @Size(max = 16) String status,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        // 页码对外 1 起、对内 0 起，与站内其它列表保持一致。
        PageResult<ProductView> result = productService.listMine(
                requireLogin(user), parseStatus(status), new PageWindow(page - 1, size));
        return Result.success(result.map(ProductResponse::ofMerchant));
    }

    @GetMapping("/{productId}")
    public Result<ProductResponse> getMine(@PathVariable long productId,
                                           @AuthenticationPrincipal AuthenticatedUser user) {
        return Result.success(ProductResponse.ofMerchant(
                productService.getMine(productId, requireLogin(user))));
    }

    @PostMapping
    public Result<ProductResponse> create(@Valid @RequestBody ProductListingRequest request,
                                          @AuthenticationPrincipal AuthenticatedUser user) {
        return Result.success(ProductResponse.ofMerchant(productService.createDraft(
                requireLogin(user), request.toListing(), request.toMedia())));
    }

    @PutMapping("/{productId}")
    public Result<ProductResponse> update(@PathVariable long productId,
                                          @Valid @RequestBody ProductListingRequest request,
                                          @AuthenticationPrincipal AuthenticatedUser user) {
        return Result.success(ProductResponse.ofMerchant(productService.editListing(
                productId, requireLogin(user), request.toListing(), request.toMedia())));
    }

    /** 发起上架。落到待审还是直接在售，由站点的上架审核开关决定。 */
    @PostMapping("/{productId}/submit")
    public Result<ProductResponse> submit(@PathVariable long productId,
                                          @AuthenticationPrincipal AuthenticatedUser user) {
        return Result.success(ProductResponse.ofMerchant(
                productService.submitForListing(productId, requireLogin(user))));
    }

    /** 商户自行下架。与管理员的强制下架不同，商户可以自己再上架。 */
    @PostMapping("/{productId}/delist")
    public Result<ProductResponse> delist(@PathVariable long productId,
                                          @AuthenticationPrincipal AuthenticatedUser user) {
        return Result.success(ProductResponse.ofMerchant(
                productService.delist(productId, requireLogin(user))));
    }

    /** 新增或修改一条规格：{@code skuId} 为空即新增。 */
    @PutMapping("/{productId}/skus")
    public Result<ProductResponse> saveSku(@PathVariable long productId,
                                           @Valid @RequestBody SkuRequest request,
                                           @AuthenticationPrincipal AuthenticatedUser user) {
        return Result.success(ProductResponse.ofMerchant(
                productService.saveSku(productId, requireLogin(user), request.toCommand())));
    }

    @PostMapping("/{productId}/skus/{skuId}/active")
    public Result<ProductResponse> changeSkuActive(@PathVariable long productId,
                                                   @PathVariable long skuId,
                                                   @RequestParam boolean active,
                                                   @AuthenticationPrincipal AuthenticatedUser user) {
        return Result.success(ProductResponse.ofMerchant(
                productService.changeSkuActive(productId, requireLogin(user), skuId, active)));
    }

    @DeleteMapping("/{productId}/skus/{skuId}")
    public Result<ProductResponse> removeSku(@PathVariable long productId,
                                             @PathVariable long skuId,
                                             @AuthenticationPrincipal AuthenticatedUser user) {
        return Result.success(ProductResponse.ofMerchant(
                productService.removeSku(productId, requireLogin(user), skuId)));
    }

    /** 不传状态表示不筛选，返回全部。 */
    private static ProductStatus parseStatus(String status) {
        if (status == null || status.isBlank()) return null;
        try {
            return ProductStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            throw new BusinessException(400, "commerce.product.invalid_status", "商品状态无效");
        }
    }

    private static long requireLogin(AuthenticatedUser user) {
        if (user == null || user.getId() == null) {
            throw new BusinessException(401, "commerce.product.login_required", "请先登录");
        }
        return user.getId();
    }

    /** 商品描述表单。商户只卖实物，不再有商品形态与发放类型。 */
    record ProductListingRequest(
            @NotBlank @Size(max = ProductListing.TITLE_MAX_LENGTH) String title,
            @Size(max = ProductListing.SUBTITLE_MAX_LENGTH) String subtitle,
            @Size(max = ProductListing.DESCRIPTION_MAX_LENGTH) String description,
            @Size(max = ProductListing.COVER_URL_MAX_LENGTH) String coverUrl,
            Long categoryId,
            /* 图册与参数：不传即清空，与整体替换的存储语义一致。局部增删由前端提交完整列表表达，
               这样"第 2 张换成另一张"不需要额外的补丁语义。 */
            @Size(max = ProductMedia.MAX_IMAGES) List<@Size(max = ProductMedia.IMAGE_URL_MAX_LENGTH) String> imageUrls,
            @Size(max = ProductMedia.MAX_ATTRIBUTES) @Valid List<AttributeRequest> attributes
    ) {
        ProductListing toListing() {
            return new ProductListing(title, subtitle, description, coverUrl, categoryId);
        }

        ProductMedia toMedia() {
            return new ProductMedia(
                    imageUrls == null ? List.of() : imageUrls,
                    attributes == null ? List.of()
                            : attributes.stream().map(AttributeRequest::toAttribute).toList());
        }
    }

    /** 一行商品参数。空名/空值的行由 {@link ProductMedia.ProductAttribute} 拒绝，这里只管长度。 */
    record AttributeRequest(
            @NotBlank @Size(max = ProductMedia.ATTRIBUTE_NAME_MAX_LENGTH) String name,
            @NotBlank @Size(max = ProductMedia.ATTRIBUTE_VALUE_MAX_LENGTH) String value
    ) {
        ProductMedia.ProductAttribute toAttribute() {
            return new ProductMedia.ProductAttribute(name, value);
        }
    }

    /**
     * 规格请求的结构与格式校验；价格组合和金额精度由 {@code SkuPricing} 负责。
     */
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
}
