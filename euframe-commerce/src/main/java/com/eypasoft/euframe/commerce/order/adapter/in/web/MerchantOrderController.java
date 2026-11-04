package com.eypasoft.euframe.commerce.order.adapter.in.web;

import com.eypasoft.euframe.commerce.application.port.in.OrderView;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.order.application.MerchantOrderService;
import com.eypasoft.euframe.commerce.order.application.OrderShippingService;
import com.eypasoft.euframe.commerce.order.domain.OrderShipment;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 商户经营自家订单的入口：查单、发货。
 *
 * <p>与商品接口一样不接受 {@code merchantId} 入参——查哪家店的订单由登录者的
 * 商户身份决定。平台侧的订单处置不在这里，它属于 {@code /api/admin/commerce}。</p>
 */
@RestController
@RequestMapping("/api/commerce/merchant/orders")
@Validated
public class MerchantOrderController {

    private final MerchantOrderService orderService;
    private final OrderShippingService shippingService;

    public MerchantOrderController(MerchantOrderService orderService, OrderShippingService shippingService) {
        this.orderService = orderService;
        this.shippingService = shippingService;
    }

    @GetMapping
    public Result<PageResult<MerchantOrderService.MerchantOrderView>> list(
            @RequestParam(required = false) @Size(max = 24) String status,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(60) int size,
            @AuthenticationPrincipal AuthenticatedUser user) {
        // 页码对外 1 起、对内 0 起，与站内其它列表保持一致。
        return Result.success(orderService.list(
                requireLogin(user), parseStatus(status), new PageWindow(page - 1, size)));
    }

    /**
     * 工作台待办计数。
     *
     * <p>键用状态名而不是枚举序号：序号会随枚举增删漂移，
     * 前端拿着一个数字还得回来对照源码。</p>
     */
    @GetMapping("/summary")
    public Result<Map<String, Long>> summary(@AuthenticationPrincipal AuthenticatedUser user) {
        Map<String, Long> byName = new LinkedHashMap<>();
        // 服务端已补齐全部状态，这里只做键名转换，顺序即枚举声明顺序
        orderService.countByStatus(requireLogin(user))
                .forEach((status, count) -> byName.put(status.name(), count));
        return Result.success(byName);
    }

    @GetMapping("/{orderId}")
    public Result<MerchantOrderService.MerchantOrderDetail> get(
            @PathVariable long orderId, @AuthenticationPrincipal AuthenticatedUser user) {
        return Result.success(orderService.get(requireLogin(user), orderId));
    }

    /** 发货：登记承运商与运单号，订单转入已发货。 */
    @PostMapping("/{orderId}/ship")
    public Result<OrderView> ship(@PathVariable long orderId,
                                  @Valid @RequestBody ShipRequest request,
                                  @AuthenticationPrincipal AuthenticatedUser user) {
        return Result.success(shippingService.ship(requireLogin(user), orderId,
                request.carrier(), request.trackingNo(), request.note()));
    }

    /** 不传状态表示不筛选，返回全部。 */
    private static OrderStatus parseStatus(String status) {
        if (status == null || status.isBlank()) return null;
        try {
            return OrderStatus.valueOf(status.trim().toUpperCase());
        } catch (IllegalArgumentException ignored) {
            throw new BusinessException(400, "commerce.order.invalid_status", "订单状态无效");
        }
    }

    private static long requireLogin(AuthenticatedUser user) {
        if (user == null || user.getId() == null) {
            throw new BusinessException(401, "commerce.order.login_required", "请先登录");
        }
        return user.getId();
    }

    /**
     * 发货表单。
     *
     * <p>注解只做格式层的事（非空、长度）；「已发过货的单不能再发」这类业务规则
     * 留在 {@link OrderShipment} 里——注解写一遍、领域再写一遍，两处迟早分叉。</p>
     */
    record ShipRequest(
            @NotBlank @Size(max = OrderShipment.CARRIER_MAX_LENGTH) String carrier,
            @NotBlank @Size(max = OrderShipment.TRACKING_NO_MAX_LENGTH) String trackingNo,
            @Size(max = OrderShipment.NOTE_MAX_LENGTH) String note
    ) { }
}
