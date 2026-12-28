package com.eypasoft.euframe.commerce.order.adapter.in.web;

import com.eypasoft.euframe.commerce.order.adapter.in.web.dto.ShippingAddressResponse;
import com.eypasoft.euframe.commerce.order.application.ShippingAddressService;
import com.eypasoft.euframe.commerce.order.domain.Consignee;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;

/**
 * 买家的收货地址簿。
 *
 * <p>归属只从登录身份取，路径上没有 userId——让调用方声明自己是谁，
 * 随后任何一处漏校验都是越权。</p>
 */
@RestController
@RequestMapping("/api/v1/commerce/addresses")
public class ShippingAddressController {

    private final ShippingAddressService addresses;

    public ShippingAddressController(ShippingAddressService addresses) {
        this.addresses = addresses;
    }

    /** 我的全部地址：默认地址在前。地址簿是十几条量级，不分页。 */
    @GetMapping(produces = "application/json")
    public ApiData<List<ShippingAddressResponse>> listMine(@AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(addresses.listMine(AuthenticatedPrincipals.requireUserId(user, "commerce.address.login_required", "请先登录")).stream()
                .map(ShippingAddressResponse::of)
                .toList());
    }

    @PostMapping(produces = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<ApiData<ShippingAddressResponse>> create(@Valid @RequestBody AddressRequest request,
                                                  @AuthenticationPrincipal AuthenticatedUser user) {
        var address = ShippingAddressResponse.of(addresses.create(
                AuthenticatedPrincipals.requireUserId(user, "commerce.address.login_required", "请先登录"), request.toConsignee(), request.makeDefault()));
        return ResponseEntity.created(URI.create("/api/v1/commerce/addresses/" + address.id()))
                .body(new ApiData<>(address));
    }

    @PutMapping(value = "/{addressId}", produces = "application/json")
    public ApiData<ShippingAddressResponse> update(@PathVariable long addressId,
                                                  @Valid @RequestBody AddressRequest request,
                                                  @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(ShippingAddressResponse.of(addresses.update(
                AuthenticatedPrincipals.requireUserId(user, "commerce.address.login_required", "请先登录"),
                addressId, request.toConsignee(), request.makeDefault())));
    }

    @PostMapping(value = "/{addressId}/default", produces = "application/json")
    public ApiData<ShippingAddressResponse> markDefault(@PathVariable long addressId,
                                                       @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(ShippingAddressResponse.of(
                addresses.markDefault(AuthenticatedPrincipals.requireUserId(user, "commerce.address.login_required", "请先登录"), addressId)));
    }

    @DeleteMapping("/{addressId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long addressId,
                               @AuthenticationPrincipal AuthenticatedUser user) {
        addresses.delete(AuthenticatedPrincipals.requireUserId(user, "commerce.address.login_required", "请先登录"), addressId);
    }
    /**
     * 收货地址请求的结构与格式校验；地址业务规则由 {@link Consignee} 负责。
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
