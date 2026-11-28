package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.user.api.DecorationCatalogAdministration;
import com.eypasoft.euframe.user.api.DecorationCatalogAdministration.CatalogItemDraft;
import com.eypasoft.euframe.user.api.DecorationCatalogAdministration.CatalogItemView;
import com.eypasoft.euframe.user.api.DecorationKind;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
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

/**
 * 系统商城装扮目录的后台管理：上架什么、长什么样、卖多少、能用多久。
 *
 * <p>定价关系到钱，限 ADMIN。只依赖用户模块的管理契约，不碰它的实现——admin 是 BFF。</p>
 */
@RestController
@PreAuthorize("hasRole('ADMIN')")
@RequestMapping("/api/v1/admin/decorations")
@Validated
public class AdminDecorationController {

    private final DecorationCatalogAdministration catalog;

    public AdminDecorationController(DecorationCatalogAdministration catalog) {
        this.catalog = catalog;
    }

    /** 目录（含未上架），带拥有人数。@param kind 不传为全部种类 */
    @GetMapping(produces = "application/json")
    public ApiData<PageResult<CatalogItemView>> list(
            @RequestParam(required = false) DecorationKind kind,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(60) int size) {
        return new ApiData<>(catalog.list(kind, new PageWindow(page - 1, size)));
    }

    @PostMapping(produces = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<ApiData<CatalogItemView>> create(@Valid @RequestBody CreateItemRequest request) {
        var item = catalog.create(request.kind(), request.item().toDraft());
        return ResponseEntity.created(URI.create("/api/v1/admin/decorations/" + item.id()))
                .body(new ApiData<>(item));
    }

    /** 种类建好就不能改，请求里不带种类。 */
    @PutMapping(value = "/{itemId}", produces = "application/json")
    public ApiData<CatalogItemView> update(@PathVariable @Positive long itemId,
                                          @Valid @RequestBody ItemRequest request) {
        return new ApiData<>(catalog.update(itemId, request.toDraft()));
    }

    /** 只能删没上架、也没人买过的；卖出过的只能下架。 */
    @DeleteMapping("/{itemId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable @Positive long itemId) {
        catalog.delete(itemId);
    }

    record CreateItemRequest(@NotNull DecorationKind kind, @NotNull @Valid ItemRequest item) { }

    /**
     * 外观字段按种类取用：头像框填 imageUrl，头衔填 titleText + color。
     * 长度上限与库表列宽一致，细则（地址形态、颜色写法、价格上限）由领域校验。
     */
    record ItemRequest(
            @NotBlank @Size(max = 40) String name,
            @Size(max = 200) String description,
            @Size(max = 500) String imageUrl,
            @Size(max = 12) String titleText,
            @Size(max = 7) String color,
            @Positive Long pricePoints,
            @DecimalMin("0.01") @Digits(integer = 6, fraction = 2) BigDecimal priceAmount,
            @Min(1) @Max(3650) Integer durationDays,
            boolean listed,
            @Min(0) @Max(9999) int sortOrder
    ) {
        CatalogItemDraft toDraft() {
            return new CatalogItemDraft(name, description, imageUrl, titleText, color,
                    pricePoints, priceAmount, durationDays, listed, sortOrder);
        }
    }
}
