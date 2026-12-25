package com.eypasoft.euframe.commerce.evaluation.application;

import com.eypasoft.euframe.commerce.application.port.in.ModerateEvaluationUseCase;
import com.eypasoft.euframe.commerce.domain.EvaluationVisibility;
import com.eypasoft.euframe.commerce.evaluation.application.port.out.ProductEvaluationPersistencePort;
import com.eypasoft.euframe.commerce.evaluation.domain.EvaluationSummary;
import com.eypasoft.euframe.commerce.evaluation.domain.ProductEvaluation;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductPersistencePort;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;

import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * 评价存储端口的内存替身。
 *
 * <p>守住与真实适配器相同的语义：公开读取滤掉被屏蔽的评价；商户范围按商品当前的归属现取；
 * 店面与商户的列表买家写的在前、默认好评在后；「待回复」不含默认好评。
 * 分页与 SQL 细节由 {@code ProductEvaluationPersistenceIntegrationTest} 在真库上覆盖。</p>
 */
final class InMemoryEvaluations implements ProductEvaluationPersistencePort {

    private final Map<Long, ProductEvaluation> stored = new LinkedHashMap<>();
    private final AtomicLong sequence = new AtomicLong();
    private final ProductPersistencePort products;

    InMemoryEvaluations(ProductPersistencePort products) {
        this.products = products;
    }

    @Override
    public ProductEvaluation save(ProductEvaluation evaluation) {
        long id = evaluation.id() == ProductEvaluation.UNSAVED_ID ? sequence.incrementAndGet() : evaluation.id();
        ProductEvaluation saved = ProductEvaluation.rehydrate(id, evaluation.productId(), evaluation.orderLineId(),
                evaluation.authorUserId(), evaluation.score(), evaluation.content(), evaluation.images(),
                evaluation.anonymous(), evaluation.systemDefault(), evaluation.createdAt(),
                evaluation.reply(), evaluation.hiding());
        stored.put(id, saved);
        return saved;
    }

    @Override
    public Optional<ProductEvaluation> findById(long evaluationId) {
        return Optional.ofNullable(stored.get(evaluationId));
    }

    @Override
    public boolean existsByOrderLine(long orderLineId) {
        return stored.values().stream().anyMatch(e -> Long.valueOf(orderLineId).equals(e.orderLineId()));
    }

    @Override
    public List<ProductEvaluation> findByOrderLineIds(Collection<Long> orderLineIds) {
        return stored.values().stream()
                .filter(e -> e.orderLineId() != null && orderLineIds.contains(e.orderLineId()))
                .toList();
    }

    @Override
    public PageResult<ProductEvaluation> findVisibleByProduct(long productId, EvaluationFilter filter,
                                                              PageWindow window) {
        Predicate<ProductEvaluation> matches = switch (filter) {
            case ALL -> e -> true;
            case WITH_IMAGES -> e -> !e.images().isEmpty();
            default -> e -> e.sentiment() == filter.sentiment();
        };
        return page(stored.values().stream()
                .filter(e -> e.productId() == productId && e.isVisible())
                .filter(matches)
                .toList(), BUYER_WRITTEN_FIRST, window);
    }

    @Override
    public EvaluationSummary summarizeVisible(long productId) {
        List<ProductEvaluation> visible = stored.values().stream()
                .filter(e -> e.productId() == productId && e.isVisible())
                .toList();
        Map<Integer, Long> counts = visible.stream()
                .collect(Collectors.groupingBy(ProductEvaluation::score, Collectors.counting()));
        return new EvaluationSummary(counts, visible.stream().filter(e -> !e.images().isEmpty()).count(),
                visible.stream().filter(ProductEvaluation::systemDefault).count());
    }

    @Override
    public PageResult<ProductEvaluation> findVisibleByMerchant(long merchantId, ReplyFilter filter,
                                                               PageWindow window) {
        return page(stored.values().stream()
                .filter(ProductEvaluation::isVisible)
                .filter(e -> products.findById(e.productId())
                        .map(product -> product.merchantId() == merchantId).orElse(false))
                .filter(e -> switch (filter) {
                    case ALL -> true;
                    case REPLIED -> e.reply() != null;
                    case UNREPLIED -> e.reply() == null && !e.systemDefault();
                })
                .toList(), BUYER_WRITTEN_FIRST, window);
    }

    @Override
    public PageResult<ProductEvaluation> findForModeration(EvaluationVisibility visibility, PageWindow window) {
        return page(stored.values().stream()
                .filter(e -> switch (visibility) {
                    case ALL -> true;
                    case VISIBLE -> e.isVisible();
                    case HIDDEN -> !e.isVisible();
                })
                .toList(), NEWEST_FIRST, window);
    }

    @Override
    public PageResult<ProductEvaluation> findForModeration(
            ModerateEvaluationUseCase.Query query, PageWindow window
    ) {
        String needle = query.keyword() == null ? null : query.keyword().toLowerCase(java.util.Locale.ROOT);
        return page(stored.values().stream()
                .filter(e -> switch (query.visibility()) {
                    case ALL -> true;
                    case VISIBLE -> e.isVisible();
                    case HIDDEN -> !e.isVisible();
                })
                .filter(e -> switch (query.focus()) {
                    case ALL -> true;
                    case NEGATIVE -> e.score() <= 2;
                    case WITH_IMAGES -> !e.images().isEmpty();
                })
                .filter(e -> query.productId() == null || e.productId() == query.productId())
                .filter(e -> query.authorUserId() == null || e.authorUserId() == query.authorUserId())
                .filter(e -> {
                    if (needle == null) return true;
                    boolean contentHit = e.content() != null
                            && e.content().toLowerCase(java.util.Locale.ROOT).contains(needle);
                    boolean replyHit = e.reply() != null && e.reply().content() != null
                            && e.reply().content().toLowerCase(java.util.Locale.ROOT).contains(needle);
                    return contentHit || replyHit;
                })
                .toList(), NEWEST_FIRST, window);
    }

    /** 新的在前，与真库的 (created_at DESC, id DESC) 一致：平台处置台用。 */
    private static final Comparator<ProductEvaluation> NEWEST_FIRST =
            Comparator.comparing(ProductEvaluation::createdAt).reversed()
                    .thenComparing(Comparator.comparingLong(ProductEvaluation::id).reversed());

    /** 买家写的在前、默认好评在后，与真库的 (is_system_default, created_at DESC, id DESC) 一致。 */
    private static final Comparator<ProductEvaluation> BUYER_WRITTEN_FIRST =
            Comparator.comparing(ProductEvaluation::systemDefault).thenComparing(NEWEST_FIRST);

    private static PageResult<ProductEvaluation> page(List<ProductEvaluation> matched,
                                                      Comparator<ProductEvaluation> order, PageWindow window) {
        List<ProductEvaluation> sorted = matched.stream().sorted(order).toList();
        return PageResult.of(sorted, window, sorted.size());
    }

}
