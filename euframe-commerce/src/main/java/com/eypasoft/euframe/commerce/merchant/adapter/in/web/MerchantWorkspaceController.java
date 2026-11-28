package com.eypasoft.euframe.commerce.merchant.adapter.in.web;

import com.eypasoft.euframe.commerce.merchant.adapter.in.web.dto.MerchantWorkspaceResponse;
import com.eypasoft.euframe.commerce.merchant.application.MerchantWorkspaceService;
import com.eypasoft.euframe.commerce.merchant.domain.Merchant;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 商户后台的入口：我的店铺。
 *
 * <p>前端的商户平台路由守卫靠它判断「能不能进」，页头靠它显示店名。
 * 与入驻接口（{@code /api/v1/commerce/merchants/applications}）分属两段路径：
 * 那是「还不是商户的人」用的，这是「已经是商户的人」用的。</p>
 */
@RestController
@RequestMapping("/api/v1/commerce/merchant/shop")
public class MerchantWorkspaceController {

    private final MerchantWorkspaceService workspace;
    private final RuntimeSettingsProvider runtimeSettings;

    public MerchantWorkspaceController(MerchantWorkspaceService workspace,
                                       RuntimeSettingsProvider runtimeSettings) {
        this.workspace = workspace;
        this.runtimeSettings = runtimeSettings;
    }

    /**
     * 查询当前登录用户的商户工作台信息；尚未开店时返回 {@code null}。
     */
    @GetMapping(produces = "application/json")
    public ApiData<MerchantWorkspaceResponse> mine(@AuthenticationPrincipal AuthenticatedUser user) {
        boolean reviewRequired = runtimeSettings.requireProductReview();
        return new ApiData<>(workspace.findMine(requireLogin(user))
                .map(found -> MerchantWorkspaceResponse.of(found, reviewRequired))
                .orElse(null));
    }

    /** 更新当前商户的店铺展示资料。 */
    @PutMapping(produces = "application/json")
    public ApiData<MerchantWorkspaceResponse> updateProfile(
            @Valid @RequestBody UpdateShopProfileRequest request,
            @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(MerchantWorkspaceResponse.of(
                workspace.updateProfile(requireLogin(user), request.displayName(), request.summary(), request.logoUrl()),
                runtimeSettings.requireProductReview()));
    }

    private static long requireLogin(AuthenticatedUser user) {
        if (user == null || user.getId() == null) {
            throw new BusinessException(401, "commerce.merchant.login_required", "请先登录");
        }
        return user.getId();
    }

    /** 店铺资料表单。长度校验与 {@link Merchant} 的不变量同口径，超长在两处都会被拒；头像地址的安全口径在应用层判。 */
    record UpdateShopProfileRequest(
            @NotBlank @Size(max = Merchant.DISPLAY_NAME_MAX_LENGTH) String displayName,
            @Size(max = Merchant.SUMMARY_MAX_LENGTH) String summary,
            @Size(max = Merchant.LOGO_URL_MAX_LENGTH) String logoUrl
    ) { }
}
