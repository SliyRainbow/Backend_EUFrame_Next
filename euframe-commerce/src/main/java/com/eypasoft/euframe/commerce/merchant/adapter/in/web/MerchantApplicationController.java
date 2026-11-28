package com.eypasoft.euframe.commerce.merchant.adapter.in.web;

import com.eypasoft.euframe.commerce.application.port.in.MerchantApplicationView;
import com.eypasoft.euframe.commerce.merchant.adapter.in.web.dto.MerchantApplicationResponse;
import com.eypasoft.euframe.commerce.merchant.application.MerchantOnboardingService;
import com.eypasoft.euframe.commerce.merchant.domain.ShopProfile;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 申请人侧的入驻入口：提交、撤回、查看自己最近一次结果。
 *
 * <p>审核相关操作不在这里——它们在 {@code /api/v1/admin/commerce} 下，
 * 由方法级鉴权把关。把两侧混在一个控制器里，URL 前缀就无法再承担第一道权限边界。</p>
 */
@RestController
@RequestMapping("/api/v1/commerce/merchants/applications")
public class MerchantApplicationController {

    private final MerchantOnboardingService onboarding;

    public MerchantApplicationController(MerchantOnboardingService onboarding) {
        this.onboarding = onboarding;
    }

    @PostMapping(produces = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiData<MerchantApplicationResponse> submit(
            @Valid @RequestBody SubmitMerchantApplicationRequest request,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        long applicantId = requireLogin(user);
        MerchantApplicationView view = onboarding.submit(applicantId,
                new ShopProfile(request.shopName(), request.intendedProducts()),
                Map.of());
        return new ApiData<>(MerchantApplicationResponse.ofOwner(view));
    }

    /**
     * 查看自己最近一次申请。
     *
     * <p>从未申请过时返回 {@code null} 而不是 404：前端据此决定显示「申请入驻」还是
     * 「审核中/已驳回」，用异常表达一个正常状态会逼调用方把 404 当控制流。</p>
     */
    @GetMapping(value = "/mine", produces = "application/json")
    public ApiData<MerchantApplicationResponse> mine(@AuthenticationPrincipal AuthenticatedUser user) {
        long applicantId = requireLogin(user);
        return new ApiData<>(onboarding.findLatestOf(applicantId)
                .map(MerchantApplicationResponse::ofOwner)
                .orElse(null));
    }

    @PostMapping(value = "/{applicationId}/withdraw", produces = "application/json")
    public ApiData<MerchantApplicationResponse> withdraw(
            @PathVariable long applicationId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        long applicantId = requireLogin(user);
        // 申请聚合校验撤回操作的所有权。
        return new ApiData<>(MerchantApplicationResponse.ofOwner(
                onboarding.withdraw(applicationId, applicantId)));
    }

    private static long requireLogin(AuthenticatedUser user) {
        if (user == null || user.getId() == null) {
            throw new BusinessException(401, "commerce.merchant.login_required", "请先登录");
        }
        return user.getId();
    }

    record SubmitMerchantApplicationRequest(
            @NotBlank @Size(max = ShopProfile.SHOP_NAME_MAX_LENGTH) String shopName,
            @NotBlank @Size(max = ShopProfile.INTENDED_PRODUCTS_MAX_LENGTH) String intendedProducts
    ) { }
}
