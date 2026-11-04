package com.eypasoft.euframe.commerce.order.adapter.in.web;

import com.eypasoft.euframe.commerce.order.adapter.in.web.dto.ShippingAddressResponse;
import com.eypasoft.euframe.commerce.order.application.ShippingAddressService;
import com.eypasoft.euframe.commerce.order.domain.Consignee;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 买家的收货地址簿。
 *
 * <p>归属只从登录身份取，路径上没有 userId——让调用方声明自己是谁，
 * 随后任何一处漏校验都是越权。</p>
 */
@RestController
@RequestMapping("/api/commerce/addresses")
public class ShippingAddressController {

    private final ShippingAddressService addresses;

    public ShippingAddressController(ShippingAddressService addresses) {
        this.addresses = addresses;
    }

    /** 我的全部地址：默认地址在前。地址簿是十几条量级，不分页。 */
    @GetMapping
    public Result<List<ShippingAddressResponse>> listMine(@AuthenticationPrincipal AuthenticatedUser user) {
        return Result.success(addresses.listMine(requireLogin(user)).stream()
                .map(ShippingAddressResponse::of)
                .toList());
    }

    @PostMapping
    public Result<ShippingAddressResponse> create(@Valid @RequestBody AddressRequest request,
                                                  @AuthenticationPrincipal AuthenticatedUser user) {
        return Result.success(ShippingAddressResponse.of(addresses.create(
                requireLogin(user), request.toConsignee(), request.makeDefault())));
    }

    @PutMapping("/{addressId}")
    public Result<ShippingAddressResponse> update(@PathVariable long addressId,
                                                  @Valid @RequestBody AddressRequest request,
                                                  @AuthenticationPrincipal AuthenticatedUser user) {
        return Result.success(ShippingAddressResponse.of(addresses.update(
                requireLogin(user), addressId, request.toConsignee(), request.makeDefault())));
    }

    @PostMapping("/{addressId}/default")
    public Result<ShippingAddressResponse> markDefault(@PathVariable long addressId,
                                                       @AuthenticationPrincipal AuthenticatedUser user) {
        return Result.success(ShippingAddressResponse.of(
                addresses.markDefault(requireLogin(user), addressId)));
    }

    @DeleteMapping("/{addressId}")
    public Result<Void> delete(@PathVariable long addressId,
                               @AuthenticationPrincipal AuthenticatedUser user) {
        addresses.delete(requireLogin(user), addressId);
        return Result.success(null);
    }

    private static long requireLogin(AuthenticatedUser user) {
        if (user == null || user.getId() == null) {
            throw new BusinessException(401, "commerce.address.login_required", "请先登录");
        }
        return user.getId();
    }

    /**
     * 地址表单。
     *
     * <p>注解只做格式层的事；「电话里得有数字」「裁掉空白后不能为空」这类规则
     * 留在 {@link Consignee} 里，两处各写一遍迟早分叉。</p>
     */
    record AddressRequest(
            @NotBlank @Size(max = Consignee.NAME_MAX_LENGTH) String receiverName,
            @NotBlank @Size(max = Consignee.PHONE_MAX_LENGTH) String receiverPhone,
            @NotBlank @Size(max = Consignee.REGION_MAX_LENGTH) String province,
            @NotBlank @Size(max = Consignee.REGION_MAX_LENGTH) String city,
            @Size(max = Consignee.REGION_MAX_LENGTH) String district,
            @NotBlank @Size(max = Consignee.DETAIL_MAX_LENGTH) String detail,
            @Size(max = Consignee.POSTAL_CODE_MAX_LENGTH) String postalCode,
            boolean makeDefault
    ) {
        Consignee toConsignee() {
            return new Consignee(receiverName, receiverPhone, province, city, district, detail, postalCode);
        }
    }
}
