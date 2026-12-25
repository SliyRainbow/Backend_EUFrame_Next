package com.eypasoft.euframe.commerce.evaluation.application;

import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.evaluation.application.port.out.ProductEvaluationPersistencePort;
import com.eypasoft.euframe.commerce.evaluation.domain.EvaluationImages;
import com.eypasoft.euframe.commerce.evaluation.domain.ProductEvaluation;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort;
import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.utils.SensitiveWordMatcher;
import com.eypasoft.euframe.moderation.application.port.in.SpeechGuard;
import com.eypasoft.euframe.moderation.application.port.in.UserSanctionQuery;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;

/**
 * 买家写评价、看自己在某张订单上写过的评价。
 *
 * <p>评价的入口是订单而不是商品页：「只有买过的人才能评」要靠订单行来证明。
 * 商品页上的评价按钮、商品 id 一概不信——商品 id 与作者都从订单里取，
 * 请求体里只收星数、文字、晒图与是否匿名。</p>
 */
@Service
public class BuyerEvaluationService {

    private final ProductEvaluationPersistencePort evaluations;
    private final OrderPersistencePort orders;
    private final UserSanctionQuery sanctions;
    private final RuntimeSettingsProvider runtimeSettings;
    private final Clock clock;

    public BuyerEvaluationService(ProductEvaluationPersistencePort evaluations, OrderPersistencePort orders,
                                  UserSanctionQuery sanctions) {
        this(evaluations, orders, sanctions, RuntimeSettingsProvider.DEFAULTS, Clock.systemUTC());
    }

    BuyerEvaluationService(ProductEvaluationPersistencePort evaluations, OrderPersistencePort orders,
                           UserSanctionQuery sanctions, Clock clock) {
        this(evaluations, orders, sanctions, RuntimeSettingsProvider.DEFAULTS, clock);
    }

    @Autowired
    public BuyerEvaluationService(ProductEvaluationPersistencePort evaluations, OrderPersistencePort orders,
                                  UserSanctionQuery sanctions, RuntimeSettingsProvider runtimeSettings) {
        this(evaluations, orders, sanctions, runtimeSettings, Clock.systemUTC());
    }

    BuyerEvaluationService(ProductEvaluationPersistencePort evaluations, OrderPersistencePort orders,
                           UserSanctionQuery sanctions, RuntimeSettingsProvider runtimeSettings, Clock clock) {
        this.evaluations = evaluations;
        this.orders = orders;
        this.sanctions = sanctions;
        this.runtimeSettings = runtimeSettings == null ? RuntimeSettingsProvider.DEFAULTS : runtimeSettings;
        this.clock = clock;
    }

    /**
     * 为一条已完成订单里的订单行写评价。
     *
     * <p>依次核验：没有被禁言（评价是公开发言，与发帖、评论同一道闸）→ 订单是本人的 →
     * 订单已完成（实物要确认收货、虚拟商品要已发放）→ 这一行属于这张订单 → 商品还在 → 还没评过。
     * 「还没评过」在并发下由 {@code uk_product_evaluation_order_line} 兜底，撞键是 409。</p>
     */
    @Transactional
    public ProductEvaluation submit(long buyerId, long orderId, long orderLineId, EvaluationDraft draft) {
        SpeechGuard.requireCanSpeak(sanctions, buyerId);
        SensitiveWordMatcher.of(runtimeSettings).requireClean(draft.content(), "商品评价");
        ShopOrder order = requireOwnOrder(buyerId, orderId);
        if (order.status() != OrderStatus.FULFILLED) {
            throw new BusinessException(409, "commerce.evaluation.order_not_fulfilled", "订单完成后才能评价");
        }
        OrderLine line = order.lines().stream()
                .filter(candidate -> candidate.id() == orderLineId)
                .findFirst()
                .orElseThrow(() -> new BusinessException(404, "commerce.evaluation.line_not_found", "订单里没有这件商品"));
        if (line.productId() == null) {
            // 商品被删后订单行的 product_id 已置空：评价要挂在商品下展示，无处可挂
            throw new BusinessException(409, "commerce.evaluation.product_gone", "商品已被删除，无法评价");
        }
        if (evaluations.existsByOrderLine(orderLineId)) {
            throw new BusinessException(409, "commerce.evaluation.already_submitted", "这件商品已经评价过了");
        }
        return evaluations.save(ProductEvaluation.submit(
                line.productId(), orderLineId, buyerId, draft.score(), draft.content(),
                new EvaluationImages(draft.imageUrls()), draft.anonymous(), clock.instant()));
    }

    /** 买家在某张订单上写过的评价：订单页据此给每一行显示「评价」或「已评价」。 */
    @Transactional(readOnly = true)
    public List<ProductEvaluation> findForOrder(long buyerId, long orderId) {
        ShopOrder order = requireOwnOrder(buyerId, orderId);
        return evaluations.findByOrderLineIds(order.lines().stream().map(OrderLine::id).toList());
    }

    /** 不是本人的订单与不存在的订单同样是 404：403 等于确认"这张订单存在"。 */
    private ShopOrder requireOwnOrder(long buyerId, long orderId) {
        return orders.findById(orderId)
                .filter(order -> order.buyerUserId() == buyerId)
                .orElseThrow(() -> new BusinessException(404, "commerce.order.not_found", "订单不存在"));
    }

    /**
     * 买家提交的评价表单。
     *
     * @param content   可为空（只打星）
     * @param imageUrls 本站上传接口返回的地址；可为空
     */
    public record EvaluationDraft(int score, String content, List<String> imageUrls, boolean anonymous) {
    }
}
