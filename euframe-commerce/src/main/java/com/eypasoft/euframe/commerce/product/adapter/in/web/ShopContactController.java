package com.eypasoft.euframe.commerce.product.adapter.in.web;

import com.eypasoft.euframe.commerce.product.application.ShopContactService;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import jakarta.validation.constraints.Min;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 客服会话入口，仅解析接待对象与商品或订单上下文，不创建或发送消息。 */
@RestController
@Validated
@RequestMapping("/api/v1/commerce/shops")
public class ShopContactController {
    private final ShopContactService contacts;

    public ShopContactController(ShopContactService contacts) { this.contacts = contacts; }

    @GetMapping(value = "/{merchantId}/contact", produces = "application/json")
    @PreAuthorize("isAuthenticated()")
    public ApiData<ShopContactService.ContactView> contact(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable @Min(1) long merchantId,
            @RequestParam(required = false) @Min(1) Long productId,
            @RequestParam(required = false) @Min(1) Long orderId) {
        Long actorId = user == null ? null : user.getId();
        if (orderId == null) {
            return new ApiData<>(contacts.contact(actorId, merchantId, productId));
        }
        return new ApiData<>(contacts.contact(actorId, merchantId, productId, orderId));
    }
}
