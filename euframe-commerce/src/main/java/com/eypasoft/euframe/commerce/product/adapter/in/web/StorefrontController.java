package com.eypasoft.euframe.commerce.product.adapter.in.web;

import com.eypasoft.euframe.commerce.product.adapter.in.web.dto.ProductCategoryResponse;
import com.eypasoft.euframe.commerce.product.adapter.in.web.dto.StorefrontDiscoveryResponse;
import com.eypasoft.euframe.commerce.product.adapter.in.web.dto.StorefrontProductResponse;
import com.eypasoft.euframe.commerce.product.application.StorefrontCurrency;
import com.eypasoft.euframe.commerce.product.application.StorefrontFilter;
import com.eypasoft.euframe.commerce.product.application.StorefrontService;
import com.eypasoft.euframe.commerce.product.application.StorefrontSort;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.response.ApiData;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;

/**
 * 店面商品的公开只读入口。
 *
 * <p>{@link StorefrontService} 按商品和店铺状态过滤可见内容。
 * 商户写入使用独立路径与所有权校验。</p>
 */
@RestController
@RequestMapping("/api/v1/commerce/storefront")
@Validated
public class StorefrontController {

    private final StorefrontService storefront;

    public StorefrontController(StorefrontService storefront) {
        this.storefront = storefront;
    }

    /**
     * 店面列表。
     *
     * @param categoryId   不传表示不限分类；传根分类时服务层会带上它启用中的子分类
     * @param keyword      按标题/副标题模糊匹配；trim 后是空串按不传处理
     * @param sort         latest / price_asc / price_desc / sales_desc / rating_desc
     * @param currencyType 可选，CASH 或 POINTS（大小写不敏感）
     * @param minPrice     可选，最低价格（非负）
     * @param maxPrice     可选，最高价格（非负，且不小于 minPrice）
     * @param inStockOnly  可选，为 true 时仅返回至少有一个有货在售规格的商品
     */
    @GetMapping(value = "/products", produces = "application/json")
    public ApiData<PageResult<StorefrontProductResponse>> list(
            @RequestParam(required = false) @Min(1) Long merchantId,
            @RequestParam(required = false) @Min(1) Long categoryId,
            @RequestParam(required = false) @Size(max = 60) String keyword,
            @RequestParam(defaultValue = "latest") String sort,
            @RequestParam(required = false) String currencyType,
            @RequestParam(required = false) BigDecimal minPrice,
            @RequestParam(required = false) BigDecimal maxPrice,
            @RequestParam(required = false) Boolean inStockOnly,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(60) int size
    ) {
        StorefrontFilter filter = new StorefrontFilter(
                StorefrontCurrency.parse(currencyType),
                minPrice,
                maxPrice,
                Boolean.TRUE.equals(inStockOnly));
        // 页码对外 1 起、对内 0 起，与站内其它列表保持一致。
        PageResult<StorefrontProductResponse> result = storefront
                .list(merchantId, categoryId, blankToNull(keyword), parseSort(sort), filter, new PageWindow(page - 1, size))
                .map(StorefrontProductResponse::of);
        return new ApiData<>(result);
    }

    /** 商品详情。非在售商品对买家等同于不存在，由服务层判定并抛 404。 */
    @GetMapping(value = "/products/{productId}", produces = "application/json")
    public ApiData<StorefrontProductResponse> get(@PathVariable long productId) {
        return new ApiData<>(StorefrontProductResponse.of(storefront.get(productId)));
    }

    /** 首页导购：上新、活动与类目预览，使用统一的在售可见性和定价规则。 */
    @GetMapping(value = "/discovery", produces = "application/json")
    public ApiData<StorefrontDiscoveryResponse> discovery() {
        return new ApiData<>(StorefrontDiscoveryResponse.of(storefront.discovery()));
    }

    /** 店面筛选用的分类。 */
    @GetMapping(value = "/categories", produces = "application/json")
    public ApiData<List<ProductCategoryResponse>> categories() {
        return new ApiData<>(storefront.categories().stream().map(ProductCategoryResponse::of).toList());
    }

    /**
     * 顶栏搜索的商品联想词。
     *
     * <p>空关键词返回空列表而不是报错：输入框被清空时前端会照常发一次请求，
     * 那不是错误场景。</p>
     */
    @GetMapping(value = "/suggest", produces = "application/json")
    public ApiData<List<String>> suggest(@RequestParam(required = false) @Size(max = 60) String keyword) {
        String trimmed = blankToNull(keyword);
        return new ApiData<>(trimmed == null ? List.of() : storefront.suggest(trimmed));
    }

    private static StorefrontSort parseSort(String sort) {
        try {
            return StorefrontSort.valueOf(sort.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            throw new BusinessException(400, "commerce.storefront.invalid_sort", "排序方式无效");
        }
    }

    private static String blankToNull(String keyword) {
        if (keyword == null) return null;
        String trimmed = keyword.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
