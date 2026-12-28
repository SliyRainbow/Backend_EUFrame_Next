package com.eypasoft.euframe.commerce.product.adapter.in.web;

import com.eypasoft.euframe.commerce.product.adapter.in.web.dto.StorefrontProductResponse;
import com.eypasoft.euframe.commerce.product.application.ProductFavoriteService;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 买家的商品收藏（心愿单）。
 *
 * <p>归属由登录身份决定，路径上没有 userId。用 PUT/DELETE 而不是 POST /toggle：
 * 收藏是一个「有或没有」的状态，PUT 与 DELETE 天然幂等——连点两下心形不会
 * 在服务端来回翻转，前端也不必担心重试把状态弄反。</p>
 */
@RestController
@RequestMapping("/api/v1/commerce/favorites")
@Validated
public class ProductFavoriteController {

    private final ProductFavoriteService favorites;

    public ProductFavoriteController(ProductFavoriteService favorites) {
        this.favorites = favorites;
    }

    /** 我收藏的商品，新收藏的在前。已下架的不出现（与店面同一可见性口径）。 */
    @GetMapping(produces = "application/json")
    public ApiData<PageResult<StorefrontProductResponse>> listMine(
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(60) int size,
            @AuthenticationPrincipal AuthenticatedUser user) {
        // 页码对外 1 起、对内 0 起，与站内其它列表保持一致。
        return new ApiData<>(favorites.listMine(
                AuthenticatedPrincipals.requireUserId(user, "commerce.product.login_required", "请先登录"), new PageWindow(page - 1, size))
                .map(StorefrontProductResponse::of));
    }

    /**
     * 这一批商品里我收藏了哪些。
     *
     * <p>店面与详情页用它渲染心形的初始状态。刻意不把 {@code favorited} 塞进店面响应：
     * 那是个对游客开放、人人拿到同一份的公开载荷，掺进一个因人而异的字段之后
     * 它就再也不能被当作公共资源缓存了。</p>
     */
    @GetMapping(value = "/contains", produces = "application/json")
    public ApiData<List<Long>> contains(@RequestParam List<Long> productIds,
                                       @AuthenticationPrincipal AuthenticatedUser user) {
        // 本段路径要求登录（SecurityConfig 的 /api/v1/commerce/**），所以游客到不了这里——
        // 前端对未登录用户直接渲染空心，根本不发这个请求。
        return new ApiData<>(List.copyOf(favorites.filterFavorited(
                AuthenticatedPrincipals.requireUserId(user, "commerce.product.login_required", "请先登录"), productIds)));
    }

    /** 收藏。返回收藏后的状态，前端据此渲染心形而不必自己猜。 */
    @PutMapping(value = "/{productId}", produces = "application/json")
    public ApiData<Boolean> add(@PathVariable long productId,
                               @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(favorites.add(AuthenticatedPrincipals.requireUserId(user, "commerce.product.login_required", "请先登录"), productId));
    }

    @DeleteMapping(value = "/{productId}", produces = "application/json")
    public ApiData<Boolean> remove(@PathVariable long productId,
                                  @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(favorites.remove(AuthenticatedPrincipals.requireUserId(user, "commerce.product.login_required", "请先登录"), productId));
    }
}
