package com.eypasoft.euframe.commerce.merchant.adapter.in.web;

import com.eypasoft.euframe.commerce.merchant.application.StorefrontShopService;
import com.eypasoft.euframe.common.response.ApiData;
import jakarta.validation.constraints.Min;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 店铺公开资料，不包含店主管理资料、联系方式或平台审核信息。 */
@RestController
@Validated
@RequestMapping("/api/v1/commerce/storefront/shops")
public class StorefrontShopController {
    private final StorefrontShopService shops;

    public StorefrontShopController(StorefrontShopService shops) { this.shops = shops; }

    @GetMapping(value = "/{merchantId}", produces = "application/json")
    public ApiData<StorefrontShopService.ShopView> get(@PathVariable @Min(1) long merchantId) {
        return new ApiData<>(shops.get(merchantId));
    }
}
