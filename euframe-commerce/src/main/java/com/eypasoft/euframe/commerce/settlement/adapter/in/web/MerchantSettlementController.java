package com.eypasoft.euframe.commerce.settlement.adapter.in.web;

import com.eypasoft.euframe.commerce.settlement.application.MerchantSettlementService.SettlementSummary;
import com.eypasoft.euframe.commerce.settlement.application.MerchantSettlementService.SettlementView;
import com.eypasoft.euframe.commerce.settlement.application.MerchantSettlementService;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 店主看本店的结算：累计到手多少、被抽成多少、还有多少在路上，以及每一张单的结算明细。
 *
 * <p>与订单接口一样不接受 merchantId 入参，哪家店由登录者决定。</p>
 */
@RestController
@RequestMapping("/api/v1/commerce/merchant/settlements")
@Validated
public class MerchantSettlementController {

    private final MerchantSettlementService settlements;

    public MerchantSettlementController(MerchantSettlementService settlements) {
        this.settlements = settlements;
    }

    @GetMapping(produces = "application/json")
    public ApiData<PageResult<SettlementView>> list(@RequestParam(defaultValue = "1") @Min(1) int page,
                                                   @RequestParam(defaultValue = "20") @Min(1) @Max(60) int size,
                                                   @AuthenticationPrincipal AuthenticatedUser user) {
        // 页码对外 1 起、对内 0 起，与站内其它列表保持一致。
        return new ApiData<>(settlements.listMine(requireLogin(user), new PageWindow(page - 1, size)));
    }

    @GetMapping(value = "/summary", produces = "application/json")
    public ApiData<SettlementSummary> summary(@AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(settlements.summaryOf(requireLogin(user)));
    }

    private static long requireLogin(AuthenticatedUser user) {
        if (user == null || user.getId() == null) {
            throw new BusinessException(401, "commerce.order.login_required", "请先登录");
        }
        return user.getId();
    }
}
