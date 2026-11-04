package com.eypasoft.euframe.commerce.merchant.adapter.in.web;

import com.eypasoft.euframe.commerce.merchant.application.ShopOffersService;
import com.eypasoft.euframe.common.response.Result;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 店面上一家店的运费与此刻在进行的满减：商品页一次取回。 */
@RestController
@RequestMapping("/api/commerce/storefront/shops/{merchantId}/offers")
public class StorefrontShopOffersController {

    private final ShopOffersService offers;

    public StorefrontShopOffersController(ShopOffersService offers) {
        this.offers = offers;
    }

    @GetMapping
    public Result<ShopOffersService.ShopOffers> get(@PathVariable long merchantId) {
        return Result.success(offers.offersOf(merchantId));
    }
}
