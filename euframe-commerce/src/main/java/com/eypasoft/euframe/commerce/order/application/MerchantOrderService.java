package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.application.port.in.OrderView;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.merchant.application.MerchantDirectory;
import com.eypasoft.euframe.commerce.merchant.application.MerchantSummary;
import com.eypasoft.euframe.commerce.merchant.application.MerchantWorkspaceService;
import com.eypasoft.euframe.commerce.merchant.domain.Merchant;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 商户后台的订单查询。
 *
 * <p>只读。接口不接受 merchantId 入参——查哪家店的订单由登录者是哪家店的店主决定，
 * 让前端传就等于把归属交给调用方声明。</p>
 *
 * <p>与买家侧 {@link OrderQueryService} 分开而不是加个参数：两侧的归属判据
 * （买家 id vs 店主身份）、可见字段与越权语义都不同，挤进一个方法就要在
 * 每个分支里重新回答「现在是谁在看」。</p>
 */
@Service
public class MerchantOrderService {

    private final OrderPersistencePort orders;
    private final MerchantWorkspaceService workspace;
    private final MerchantDirectory merchants;
    private final IdentityAccountDirectory accounts;

    public MerchantOrderService(OrderPersistencePort orders, MerchantWorkspaceService workspace,
                                MerchantDirectory merchants, IdentityAccountDirectory accounts) {
        this.orders = orders;
        this.workspace = workspace;
        this.merchants = merchants;
        this.accounts = accounts;
    }

    /** 本店订单列表，新单在前。{@code status} 为 null 表示不筛选。 */
    @Transactional(readOnly = true)
    public PageResult<MerchantOrderView> list(long userId, OrderStatus status, PageWindow window) {
        Merchant merchant = workspace.requireMerchant(userId);
        PageResult<ShopOrder> page = orders.findByMerchant(merchant.id(), status, window);
        Map<Long, IdentityAccountView> buyers = resolveBuyers(page.content());
        // 本店名片整页只取一次：订单视图买家、商户、平台共用，字段要齐
        MerchantSummary seller = merchants.summaryOf(merchant);
        return page.map(order -> toMerchantView(order, seller, buyers));
    }

    /** 本店订单详情，带状态迁移事件。不是本店的订单是 404，不是 403。 */
    @Transactional(readOnly = true)
    public MerchantOrderDetail get(long userId, long orderId) {
        Merchant merchant = workspace.requireMerchant(userId);
        ShopOrder order = requireOwnOrder(merchant, orderId);
        return new MerchantOrderDetail(
                toMerchantView(order, merchants.summaryOf(merchant), resolveBuyers(List.of(order))),
                orders.findEvents(orderId));
    }

    /**
     * 工作台待办：各状态的订单数。
     *
     * <p>一次 GROUP BY 取齐并补全缺失的状态——前端拿到的永远是完整的五个键，
     * 不必为「这个状态没有订单所以键不存在」写判空。</p>
     */
    @Transactional(readOnly = true)
    public Map<OrderStatus, Long> countByStatus(long userId) {
        long merchantId = workspace.requireMerchant(userId).id();
        Map<OrderStatus, Long> counts = new EnumMap<>(OrderStatus.class);
        for (OrderStatus status : OrderStatus.values()) counts.put(status, 0L);
        counts.putAll(orders.countByMerchantGroupedByStatus(merchantId));
        return counts;
    }

    private ShopOrder requireOwnOrder(Merchant merchant, long orderId) {
        return orders.findById(orderId)
                .filter(order -> order.merchantId() == merchant.id())
                .orElseThrow(() -> new BusinessException(404, "commerce.order.not_found", "订单不存在"));
    }

    /** 批量加载当前页订单买家的账户名片（展示名与头像），避免逐单查询。 */
    private Map<Long, IdentityAccountView> resolveBuyers(List<ShopOrder> page) {
        List<Long> buyerIds = page.stream().map(ShopOrder::buyerUserId).distinct().toList();
        if (buyerIds.isEmpty()) return Map.of();
        return accounts.findByIds(buyerIds);
    }

    private MerchantOrderView toMerchantView(ShopOrder order, MerchantSummary seller,
                                             Map<Long, IdentityAccountView> buyers) {
        IdentityAccountView buyer = buyers.get(order.buyerUserId());
        String buyerName = buyer != null ? buyer.displayName() : null;
        String buyerAvatarUrl = buyer != null && buyer.avatar() != null && !buyer.avatar().isBlank()
                ? buyer.avatar().trim()
                : null;
        return new MerchantOrderView(OrderViews.of(order, seller), buyerName, buyerAvatarUrl);
    }

    /**
     * 商户视角的订单：标准订单视图 + 买家展示名与头像地址。
     *
     * <p>买家名与头像不塞进 {@code OrderView}：那份投影买家自己也在用，
     * 买家身份摘要仅对商户履约核单有意义。</p>
     */
    public record MerchantOrderView(OrderView order, String buyerName, String buyerAvatarUrl) {

        public MerchantOrderView(OrderView order, String buyerName) {
            this(order, buyerName, null);
        }
    }

    /** 订单详情：商户视图 + 审计轨迹。 */
    public record MerchantOrderDetail(MerchantOrderView order,
                                      List<OrderPersistencePort.OrderEventRecord> events) { }
}
