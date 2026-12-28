package com.eypasoft.euframe.commerce.order.adapter.in.web;

import com.eypasoft.euframe.commerce.order.application.CartService;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.PathVariable;

import java.util.List;

/**
 * 买家的购物车。
 *
 * <p>归属只从登录身份取，不接受任何 userId 入参——让前端传买家 id
 * 就等于把「这是谁的购物车」交给调用方声明。</p>
 */
@RestController
@RequestMapping("/api/v1/commerce/cart")
@Validated
public class CartController {

    private final CartService cartService;

    public CartController(CartService cartService) {
        this.cartService = cartService;
    }

    @GetMapping(produces = "application/json")
    public ApiData<List<CartService.CartItemView>> list(@AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(cartService.list(AuthenticatedPrincipals.requireUserId(user, "commerce.cart.login_required", "请先登录")));
    }

    /** 加购。同一规格已在购物车时数量合并。 */
    @PostMapping(value = "/items", produces = "application/json")
    public ApiData<CartService.CartItemView> add(@Valid @RequestBody AddItemRequest request,
                                                @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(cartService.add(
                AuthenticatedPrincipals.requireUserId(user, "commerce.cart.login_required", "请先登录"), request.skuId(), request.quantity()));
    }

    @PutMapping(value = "/items/{itemId}", produces = "application/json")
    public ApiData<CartService.CartItemView> changeQuantity(@PathVariable long itemId,
                                                           @Valid @RequestBody ChangeQuantityRequest request,
                                                           @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(cartService.changeQuantity(
                AuthenticatedPrincipals.requireUserId(user, "commerce.cart.login_required", "请先登录"), itemId, request.quantity()));
    }

    @DeleteMapping("/items")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@Valid @RequestBody RemoveItemsRequest request,
                               @AuthenticationPrincipal AuthenticatedUser user) {
        cartService.remove(AuthenticatedPrincipals.requireUserId(user, "commerce.cart.login_required", "请先登录"), request.itemIds());
    }
    record AddItemRequest(@NotNull Long skuId, @Min(1) int quantity) { }

    record ChangeQuantityRequest(@Min(1) int quantity) { }

    record RemoveItemsRequest(@NotEmpty List<Long> itemIds) { }
}
