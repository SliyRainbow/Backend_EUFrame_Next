package com.eypasoft.euframe.user.decoration.adapter.in.web;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.user.api.DecorationKind;
import com.eypasoft.euframe.user.decoration.application.Appearance;
import com.eypasoft.euframe.user.decoration.application.DecorationItemView;
import com.eypasoft.euframe.user.decoration.application.DecorationShopService;
import com.eypasoft.euframe.user.decoration.application.WardrobeService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 系统商城对游客开放的两件事：逛在卖的装扮，看别人穿着什么。只读。
 * 买、穿戴在 {@link MyDecorationController}，要登录。
 */
@RestController
@RequestMapping("/api/v1/decorations")
@Validated
public class DecorationShopController {

    private final DecorationShopService shop;
    private final WardrobeService wardrobe;

    public DecorationShopController(DecorationShopService shop, WardrobeService wardrobe) {
        this.shop = shop;
        this.wardrobe = wardrobe;
    }

    /** 在卖的装扮，按种类、排序值排列。@param kind 不传为全部种类 */
    @GetMapping(value = "/shop", produces = "application/json")
    public ApiData<PageResult<DecorationItemView>> listForSale(
            @RequestParam(required = false) DecorationKind kind,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "24") @Min(1) @Max(60) int size) {
        // 页码对外 1 起、对内 0 起，与站内其它列表保持一致。
        return new ApiData<>(shop.listForSale(kind, new PageWindow(page - 1, size)));
    }

    /**
     * 一批用户此刻穿着的头像框与头衔，评论区、关注列表一页取一次。
     * 什么都没穿的人不在结果里。
     */
    @GetMapping(value = "/appearances", produces = "application/json")
    public ApiData<Map<Long, Appearance>> appearances(
            @RequestParam @NotEmpty @Size(max = WardrobeService.MAX_APPEARANCE_BATCH) List<@Positive Long> userIds) {
        return new ApiData<>(wardrobe.appearancesOf(userIds.stream().distinct().toList()));
    }
}
