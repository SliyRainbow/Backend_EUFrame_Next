package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.user.api.ContentPassPlanAdministration;
import com.eypasoft.euframe.user.api.ContentPassPlanAdministration.PlanDraft;
import com.eypasoft.euframe.user.api.ContentPassPlanAdministration.PlanView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;

/**
 * 内容通行证套餐的后台管理：用户中心卖哪几档、各自多少天、多少钱。
 *
 * <p>定价关系到钱，限 ADMIN。只依赖用户模块的管理契约——admin 是 BFF。</p>
 */
@RestController
@PreAuthorize("hasRole('ADMIN')")
@RequestMapping("/api/admin/content-pass-plans")
@Validated
public class AdminContentPassPlanController {

    private final ContentPassPlanAdministration plans;

    public AdminContentPassPlanController(ContentPassPlanAdministration plans) {
        this.plans = plans;
    }

    /** 全部套餐（含未上架），带卖出次数。 */
    @GetMapping
    public Result<List<PlanView>> list() {
        return Result.success(plans.list());
    }

    @PostMapping
    public Result<PlanView> create(@Valid @RequestBody PlanRequest request) {
        return Result.success(plans.create(request.toDraft()));
    }

    @PutMapping("/{planId}")
    public Result<PlanView> update(@PathVariable @Positive long planId, @Valid @RequestBody PlanRequest request) {
        return Result.success(plans.update(planId, request.toDraft()));
    }

    /** 只能删没上架、也没卖出过的；卖出过的只能下架。 */
    @DeleteMapping("/{planId}")
    public Result<Void> delete(@PathVariable @Positive long planId) {
        plans.delete(planId);
        return Result.success(null);
    }

    /** 长度上限与库表列宽一致，细则（价格上限、时长）由领域校验。 */
    record PlanRequest(
            @NotBlank @Size(max = 40) String name,
            @Size(max = 200) String description,
            @NotBlank @Pattern(regexp = "TEEN|MATURE|ADULT") String maxRating,
            @Min(1) @Max(3650) Integer durationDays,
            @Positive Long pricePoints,
            @DecimalMin("0.01") @Digits(integer = 6, fraction = 2) BigDecimal priceAmount,
            boolean listed,
            @Min(0) @Max(9999) int sortOrder
    ) {
        PlanDraft toDraft() {
            return new PlanDraft(name, description, maxRating, durationDays, pricePoints, priceAmount, listed, sortOrder);
        }
    }
}
