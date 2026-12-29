package com.eypasoft.euframe.commerce.aftersale.adapter.in.web;

import com.eypasoft.euframe.commerce.aftersale.application.MerchantAfterSaleService;
import com.eypasoft.euframe.commerce.aftersale.application.MerchantReturnAddressService;
import com.eypasoft.euframe.commerce.aftersale.application.port.out.AfterSaleEvidenceMediaPort;
import com.eypasoft.euframe.commerce.aftersale.domain.AfterSale;
import com.eypasoft.euframe.commerce.application.port.in.AfterSaleDetail;
import com.eypasoft.euframe.commerce.application.port.in.AfterSaleView;
import com.eypasoft.euframe.commerce.domain.AfterSaleStatus;
import com.eypasoft.euframe.commerce.order.domain.Consignee;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Locale;

/**
 * 店主处理本店的售后：同意、拒绝、确认收到退货，以及查看；还有本店的退货地址（同意退货时买家照着它寄回）。
 *
 * <p>与订单接口一样不接受 merchantId 入参，哪家店由登录者决定。平台裁定不在这里，
 * 它属于 {@code /api/v1/admin/commerce}。</p>
 */
@RestController
@RequestMapping("/api/v1/commerce/merchant")
@Validated
public class MerchantAfterSaleController {

    private final MerchantAfterSaleService afterSales;
    private final MerchantReturnAddressService returnAddresses;

    public MerchantAfterSaleController(MerchantAfterSaleService afterSales,
                                       MerchantReturnAddressService returnAddresses) {
        this.afterSales = afterSales;
        this.returnAddresses = returnAddresses;
    }

    /** 不传状态即全部；待答复的是 REQUESTED，待确认收到退货的是 RETURN_SHIPPED。 */
    @GetMapping(value = "/claims", produces = "application/json")
    public ApiData<PageResult<AfterSaleView>> list(@RequestParam(required = false) @Size(max = 24) String status,
                                                  @RequestParam(defaultValue = "1") @Min(1) int page,
                                                  @RequestParam(defaultValue = "20") @Min(1) @Max(60) int size,
                                                  @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(afterSales.list(AuthenticatedPrincipals.requireUserId(user, "commerce.order.login_required", "请先登录"), parseStatus(status),
                new PageWindow(page - 1, size)));
    }

    @GetMapping(value = "/claims/{afterSaleId}", produces = "application/json")
    public ApiData<AfterSaleDetail> get(@PathVariable long afterSaleId,
                                       @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(afterSales.get(AuthenticatedPrincipals.requireUserId(user, "commerce.order.login_required", "请先登录"), afterSaleId));
    }

    @GetMapping(value = "/orders/{orderId}/claims", produces = "application/json")
    public ApiData<List<AfterSaleView>> ofOrder(@PathVariable long orderId,
                                               @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(afterSales.ofOrder(AuthenticatedPrincipals.requireUserId(user, "commerce.order.login_required", "请先登录"), orderId));
    }

    @PostMapping(value = "/claims/{afterSaleId}/approve", produces = "application/json")
    public ApiData<AfterSaleView> approve(@PathVariable long afterSaleId,
                                         @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(afterSales.approve(AuthenticatedPrincipals.requireUserId(user, "commerce.order.login_required", "请先登录"), afterSaleId));
    }

    @PostMapping(value = "/claims/{afterSaleId}/reject", produces = "application/json")
    public ApiData<AfterSaleView> reject(@PathVariable long afterSaleId,
                                        @Valid @RequestBody RejectRequest request,
                                        @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(afterSales.reject(
                AuthenticatedPrincipals.requireUserId(user, "commerce.order.login_required", "请先登录"),
                afterSaleId, request.note(), request.evidenceAssetIds()));
    }

    @PostMapping(value = "/claims/{afterSaleId}/receipt", produces = "application/json")
    public ApiData<AfterSaleView> receiveReturn(@PathVariable long afterSaleId,
                                               @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(afterSales.receiveReturn(AuthenticatedPrincipals.requireUserId(user, "commerce.order.login_required", "请先登录"), afterSaleId));
    }

    /** 本店的退货地址；还没设时 data 为 null。 */
    @GetMapping(value = "/returns/address", produces = "application/json")
    public ApiData<ReturnAddressResponse> returnAddress(@AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(returnAddresses.get(
                AuthenticatedPrincipals.requireUserId(user, "commerce.order.login_required", "请先登录")).map(ReturnAddressResponse::of).orElse(null));
    }

    /** 整份替换。已经同意了的退货不受影响：售后单里存的是同意那一刻的快照。 */
    @PutMapping(value = "/returns/address", produces = "application/json")
    public ApiData<ReturnAddressResponse> saveReturnAddress(@Valid @RequestBody ReturnAddressRequest request,
                                                           @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(ReturnAddressResponse.of(
                returnAddresses.save(AuthenticatedPrincipals.requireUserId(user, "commerce.order.login_required", "请先登录"), request.toConsignee())));
    }

    private static AfterSaleStatus parseStatus(String status) {
        if (status == null || status.isBlank()) return null;
        try {
            return AfterSaleStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            throw new BusinessException(400, "commerce.after_sale.invalid_status", "售后状态无效");
        }
    }
    record RejectRequest(@NotBlank @Size(max = AfterSale.TEXT_MAX_LENGTH) String note,
                         @Size(max = AfterSaleEvidenceMediaPort.MAX_EVIDENCE_PER_EVENT)
                         List<@NotNull @Min(1) Long> evidenceAssetIds) {
        RejectRequest(String note) {
            this(note, null);
        }
    }

    /** 字段与收货地址同一套（{@link Consignee}）：格式层只管非空与长度，「怎样算有效地址」在值对象里。 */
    record ReturnAddressRequest(
            @NotBlank @Size(max = Consignee.NAME_MAX_LENGTH) String receiverName,
            @NotBlank @Size(max = Consignee.PHONE_MAX_LENGTH) String receiverPhone,
            @NotBlank @Size(max = Consignee.REGION_MAX_LENGTH) String province,
            @NotBlank @Size(max = Consignee.REGION_MAX_LENGTH) String city,
            @Size(max = Consignee.REGION_MAX_LENGTH) String district,
            @NotBlank @Size(max = Consignee.DETAIL_MAX_LENGTH) String detail,
            @Size(max = Consignee.POSTAL_CODE_MAX_LENGTH) String postalCode
    ) {
        Consignee toConsignee() {
            return new Consignee(receiverName, receiverPhone, province, city, district, detail, postalCode);
        }
    }

    record ReturnAddressResponse(String receiverName, String receiverPhone, String province, String city,
                                 String district, String detail, String postalCode) {
        static ReturnAddressResponse of(Consignee address) {
            return new ReturnAddressResponse(address.name(), address.phone(), address.province(), address.city(),
                    address.district(), address.detail(), address.postalCode());
        }
    }
}
