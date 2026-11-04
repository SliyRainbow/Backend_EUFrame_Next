package com.eypasoft.euframe.commerce.product.adapter.in.web;

import com.eypasoft.euframe.commerce.product.adapter.in.web.dto.ProductCategoryResponse;
import com.eypasoft.euframe.commerce.product.adapter.in.web.dto.StorefrontProductResponse;
import com.eypasoft.euframe.commerce.product.application.StorefrontService;
import com.eypasoft.euframe.commerce.product.application.StorefrontSort;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.response.Result;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 店面：买家（含游客）浏览商品的入口。
 *
 * <p>路径单独用 {@code /storefront/} 一段而不是直接挂 {@code /api/commerce/products}：
 * 这一整段在 SecurityConfig 里是 GET permitAll，段名独立就不会和商户侧
 * {@code /api/commerce/merchant/products} 的鉴权规则在前缀上纠缠——
 * 安全规则的边界应当一眼看得出来，而不是靠推演 ant 匹配的优先级。</p>
 *
 * <p>没有任何方法接受身份参数：能看到什么只取决于商品状态，与登录与否无关。
 * 「只返回在售商品」由 {@link StorefrontService} 保证，不在这里过滤——
 * 展示层过滤意味着每多一个入口就多一次忘记过滤的机会。</p>
 */
@RestController
@RequestMapping("/api/commerce/storefront")
@Validated
public class StorefrontController {

    private final StorefrontService storefront;

    public StorefrontController(StorefrontService storefront) {
        this.storefront = storefront;
    }

    /**
     * 店面列表。
     *
     * @param categoryId 不传表示不限分类；传根分类时服务层会带上它启用中的子分类
     * @param keyword    按标题/副标题模糊匹配；trim 后是空串按不传处理
     * @param sort       latest / price_asc / price_desc
     */
    @GetMapping("/products")
    public Result<PageResult<StorefrontProductResponse>> list(
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) @Size(max = 60) String keyword,
            @RequestParam(defaultValue = "latest") String sort,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(60) int size
    ) {
        // 页码对外 1 起、对内 0 起，与站内其它列表保持一致。
        PageResult<StorefrontProductResponse> result = storefront
                .list(categoryId, blankToNull(keyword), parseSort(sort), new PageWindow(page - 1, size))
                .map(view -> StorefrontProductResponse.of(view).withoutSkus());
        return Result.success(result);
    }

    /** 商品详情。非在售商品对买家等同于不存在，由服务层判定并抛 404。 */
    @GetMapping("/products/{productId}")
    public Result<StorefrontProductResponse> get(@PathVariable long productId) {
        return Result.success(StorefrontProductResponse.of(storefront.get(productId)));
    }

    /** 店面筛选用的分类。 */
    @GetMapping("/categories")
    public Result<List<ProductCategoryResponse>> categories() {
        return Result.success(storefront.categories().stream().map(ProductCategoryResponse::of).toList());
    }

    /**
     * 顶栏搜索的商品联想词。
     *
     * <p>空关键词返回空列表而不是报错：输入框被清空时前端会照常发一次请求，
     * 那不是错误场景。</p>
     */
    @GetMapping("/suggest")
    public Result<List<String>> suggest(@RequestParam(required = false) @Size(max = 60) String keyword) {
        String trimmed = blankToNull(keyword);
        return Result.success(trimmed == null ? List.of() : storefront.suggest(trimmed));
    }

    private static StorefrontSort parseSort(String sort) {
        try {
            return StorefrontSort.valueOf(sort.trim().toUpperCase());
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
