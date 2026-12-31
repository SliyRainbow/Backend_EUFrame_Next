package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.commerce.product.application.port.out.PurchaseSku;

import com.eypasoft.euframe.commerce.domain.ProductStatus;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductPersistencePort;
import com.eypasoft.euframe.commerce.product.domain.Product;
import com.eypasoft.euframe.commerce.product.domain.ProductSku;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 商品存储端口的内存替身。
 *
 * <p>手写而不是 Mockito：这个端口的关键行为是"保存时给新聚合与新规格分配 id"，
 * 用打桩表达要在每个用例里重复一遍保存语义，很快就会各写各的。真库行为由
 * {@code ProductPersistenceIntegrationTest} 覆盖。</p>
 */
public final class InMemoryProducts implements ProductPersistencePort {

    @Override
    public Map<Long, PurchaseSku> findPurchaseSkus(java.util.Collection<Long> ids) {
        var result = new LinkedHashMap<Long, PurchaseSku>();
        for (Product product : stored.values()) {
            for (ProductSku sku : product.skus()) {
                if (!ids.contains(sku.id())) continue;
                String image = sku.imageUrl() != null ? sku.imageUrl() : product.listing().coverUrl();
                if (image == null && !product.media().imageUrls().isEmpty()) image = product.media().imageUrls().getFirst();
                result.put(sku.id(), new PurchaseSku(
                        product.id(), product.merchantId(), product.status(), product.listing().title(),
                        product.listing().coverUrl(), image, sku));
            }
        }
        return result;
    }

    private final Map<Long, Product> stored = new LinkedHashMap<>();
    private final Map<Long, Long> salesQuantity = new LinkedHashMap<>();
    private final Map<Long, Long> favoriteCounts = new LinkedHashMap<>();
    private final Map<Long, Double> averageRatings = new LinkedHashMap<>();
    private final Map<Long, Long> reviewCounts = new LinkedHashMap<>();
    private final AtomicLong productSequence = new AtomicLong();
    private final AtomicLong skuSequence = new AtomicLong();
    private int listedCardsByIdsCalls;

    public void setSalesMetrics(long productId, long soldQuantity, long favorites) {
        salesQuantity.put(productId, soldQuantity);
        favoriteCounts.put(productId, favorites);
    }

    public void setRatingMetrics(long productId, Double averageScore, long reviews) {
        if (averageScore == null) {
            averageRatings.remove(productId);
        } else {
            averageRatings.put(productId, averageScore);
        }
        reviewCounts.put(productId, reviews);
    }

    @Override
    public Product save(Product product) {
        long id = product.id() == Product.UNSAVED_ID ? productSequence.incrementAndGet() : product.id();
        List<ProductSku> persisted = product.skus().stream().map(this::withId).toList();
        Product saved = Product.rehydrate(id, product.merchantId(), product.listing(), product.media(),
                product.status(), product.reviewerUserId(), product.reviewNote(),
                product.reviewedAt(), product.listedAt(), persisted);
        stored.put(id, saved);
        return saved;
    }

    @Override
    public Optional<Product> findById(long productId) {
        return Optional.ofNullable(stored.get(productId));
    }

    @Override
    public Optional<Product> findBySkuId(long skuId) {
        return stored.values().stream()
                .filter(p -> p.skus().stream().anyMatch(s -> s.id() == skuId))
                .findFirst();
    }

    @Override
    public PageResult<Product> findByMerchant(long merchantId, ProductStatus status, PageWindow window) {
        return page(stored.values().stream()
                .filter(p -> p.merchantId() == merchantId)
                .filter(p -> status == null || p.status() == status)
                .sorted(Comparator.comparingLong(Product::id).reversed())
                .toList(), window);
    }

    @Override
    public PageResult<Product> findByStatus(ProductStatus status, PageWindow window) {
        return page(stored.values().stream()
                .filter(p -> p.status() == status)
                .sorted(Comparator.comparingLong(Product::id))
                .toList(), window);
    }

    @Override
    public long countByStatus(ProductStatus status) {
        return stored.values().stream()
                .filter(p -> p.status() == status)
                .count();
    }

    @Override
    public long countByMerchantAndStatus(long merchantId, ProductStatus status) {
        return stored.values().stream()
                .filter(p -> p.merchantId() == merchantId && p.status() == status)
                .count();
    }

    @Override
    public PageResult<Product> findListed(Long merchantId, List<Long> categoryIds, String keyword, StorefrontSort sort,
                                          StorefrontFilter filter, PageWindow window) {
        StorefrontFilter effective = filter == null ? StorefrontFilter.NONE : filter;
        return page(stored.values().stream()
                .filter(p -> merchantId == null || p.merchantId() == merchantId)
                .filter(p -> p.status() == ProductStatus.LISTED)
                .filter(p -> categoryIds == null || categoryIds.isEmpty()
                        || categoryIds.contains(p.listing().categoryId()))
                .filter(p -> keyword == null || matchesKeyword(p, keyword))
                .filter(p -> matchesFilter(p, effective))
                .sorted(orderFor(sort, effective.isPointsPricing()))
                .toList(), window);
    }

    @Override
    public PageResult<ProductCard> findListedCards(Long merchantId, List<Long> categoryIds, String keyword,
                                                   StorefrontSort sort, StorefrontFilter filter, PageWindow window) {
        return findListed(merchantId, categoryIds, keyword, sort, filter, window).map(InMemoryProducts::toCard);
    }

    @Override
    public List<String> suggestListedTitles(String keyword, int limit) {
        if (keyword == null || keyword.isBlank() || limit <= 0) return List.of();
        String lowered = keyword.trim().toLowerCase(Locale.ROOT);
        // 与 JPA 查询同口径：只匹配标题，不匹配副标题
        return stored.values().stream()
                .filter(p -> p.status() == ProductStatus.LISTED)
                .map(p -> p.listing().title())
                .filter(title -> title.toLowerCase(Locale.ROOT).contains(lowered))
                .limit(limit)
                .toList();
    }

    /** 端口约定 keyword 是原始关键词（拼 LIKE 模式是 JPA 适配器的事），这里按小写包含匹配。 */
    private static boolean matchesKeyword(Product product, String keyword) {
        String lowered = keyword.trim().toLowerCase(Locale.ROOT);
        return product.listing().title().toLowerCase(Locale.ROOT).contains(lowered)
                || (product.listing().subtitle() != null
                    && product.listing().subtitle().toLowerCase(Locale.ROOT).contains(lowered));
    }

    private static boolean matchesFilter(Product product, StorefrontFilter filter) {
        if (!filter.hasSkuPredicates()) return true;
        return product.skus().stream().anyMatch(sku -> matchesSku(sku, filter));
    }

    private static boolean matchesSku(ProductSku sku, StorefrontFilter filter) {
        if (!sku.isActive()) return false;
        if (filter.inStockOnly() && sku.stockQuantity() != null && sku.stockQuantity() <= 0) return false;
        if (filter.isPointsPricing()) {
            Long points = sku.pricing().points();
            if (points == null) return false;
            BigDecimal value = BigDecimal.valueOf(points);
            if (filter.minPrice() != null && value.compareTo(filter.minPrice()) < 0) return false;
            return filter.maxPrice() == null || value.compareTo(filter.maxPrice()) <= 0;
        }
        BigDecimal cash = sku.pricing().amount();
        if (filter.currencyType() == StorefrontCurrency.CASH && cash == null) return false;
        if (filter.minPrice() != null && (cash == null || cash.compareTo(filter.minPrice()) < 0)) return false;
        return filter.maxPrice() == null || (cash != null && cash.compareTo(filter.maxPrice()) <= 0);
    }

    private Comparator<Product> orderFor(StorefrontSort sort, boolean pointsPricing) {
        Comparator<Product> newest = Comparator.comparing(Product::listedAt,
                        Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(Comparator.comparingLong(Product::id).reversed());
        return switch (sort) {
            case LATEST -> newest;
            case PRICE_ASC -> pointsPricing
                    ? Comparator.comparing(InMemoryProducts::minPointsPrice,
                                    Comparator.nullsLast(Comparator.naturalOrder()))
                            .thenComparingLong(Product::id)
                    : Comparator.comparing(InMemoryProducts::minCashPrice,
                                    Comparator.nullsLast(Comparator.naturalOrder()))
                            .thenComparingLong(Product::id);
            case PRICE_DESC -> pointsPricing
                    ? Comparator.comparing(InMemoryProducts::minPointsPrice,
                                    Comparator.nullsLast(Comparator.reverseOrder()))
                            .thenComparingLong(Product::id)
                    : Comparator.comparing(InMemoryProducts::minCashPrice,
                                    Comparator.nullsLast(Comparator.reverseOrder()))
                            .thenComparingLong(Product::id);
            case SALES_DESC -> Comparator.comparingLong((Product p) -> salesQuantity.getOrDefault(p.id(), 0L))
                    .reversed()
                    .thenComparing(Comparator.comparingLong((Product p) -> favoriteCounts.getOrDefault(p.id(), 0L))
                            .reversed())
                    .thenComparing(newest);
            case RATING_DESC -> Comparator.comparing((Product p) -> averageRatings.get(p.id()),
                            Comparator.nullsLast(Comparator.reverseOrder()))
                    .thenComparing(Comparator.comparingLong((Product p) -> reviewCounts.getOrDefault(p.id(), 0L))
                            .reversed())
                    .thenComparing(newest);
        };
    }

    /** 现金起价：在售规格的最低现金价。纯积分商品得 null，排序时沉底——与真库的 NULLS LAST 对齐。 */
    private static BigDecimal minCashPrice(Product product) {
        return product.skus().stream()
                .filter(ProductSku::isActive)
                .map(sku -> sku.pricing().amount())
                .filter(Objects::nonNull)
                .min(Comparator.naturalOrder())
                .orElse(null);
    }

    /** 积分起价：在售规格的最低积分价。无积分定价的商品得 null，排序时沉底。 */
    private static Long minPointsPrice(Product product) {
        return product.skus().stream()
                .filter(ProductSku::isActive)
                .map(sku -> sku.pricing().points())
                .filter(Objects::nonNull)
                .min(Comparator.naturalOrder())
                .orElse(null);
    }

    @Override
    public void deleteById(long productId) {
        stored.remove(productId);
    }

    @Override
    public List<Product> findListedByIds(java.util.Collection<Long> productIds) {
        if (productIds == null || productIds.isEmpty()) return List.of();
        // 与真实适配器同约定：只返回在售的，且不保证与入参同序
        return productIds.stream()
                .map(stored::get)
                .filter(product -> product != null && product.status() == ProductStatus.LISTED)
                .toList();
    }

    @Override
    public List<Product> findAvailableLatest(int limit) {
        return stored.values().stream().filter(product -> product.status() == ProductStatus.LISTED)
                .filter(product -> product.skus().stream().anyMatch(sku -> sku.isActive() && (sku.stockQuantity() == null || sku.stockQuantity() > 0)))
                .sorted(orderFor(StorefrontSort.LATEST, false)).limit(limit).toList();
    }

    @Override
    public List<Long> findAvailableLatestIds(int limit) {
        return limit <= 0 ? List.of() : findAvailableLatest(limit).stream().map(Product::id).toList();
    }

    @Override
    public List<ProductCard> findListedCardsByIds(java.util.Collection<Long> productIds) {
        listedCardsByIdsCalls++;
        return findListedByIds(productIds).stream().map(InMemoryProducts::toCard).toList();
    }

    public int listedCardsByIdsCalls() {
        return listedCardsByIdsCalls;
    }

    private static ProductCard toCard(Product product) {
        List<ActiveSkuPricing> activeSkus = product.skus().stream()
                .filter(ProductSku::isActive)
                .map(sku -> new ActiveSkuPricing(
                        sku.pricing().amount(),
                        sku.pricing().points(),
                        sku.pricing().originalAmount(),
                        sku.stockQuantity()))
                .toList();
        return new ProductCard(
                product.id(),
                product.merchantId(),
                product.listing().categoryId(),
                product.listing().title(),
                product.listing().subtitle(),
                product.listing().coverUrl(),
                product.listedAt(),
                activeSkus);
    }

    @Override
    public List<CategoryPreview> findCategoryPreviews(int categoryLimit, int productsPerCategory) {
        Map<Long, List<Long>> selected = new java.util.TreeMap<>();
        for (var product : findAvailableLatest(stored.size())) {
            Long categoryId = product.listing().categoryId();
            if (categoryId != null) selected.computeIfAbsent(categoryId, ignored -> new java.util.ArrayList<>()).add(product.id());
        }
        return selected.entrySet().stream().limit(categoryLimit)
                .map(entry -> new CategoryPreview(entry.getKey(), entry.getValue().stream().limit(productsPerCategory).toList())).toList();
    }

    /** 直接塞入一件已落库的商品，省去测试里先 draft 再 save 的铺垫。 */
    public Product seed(Product product) {
        return save(product);
    }

    public boolean contains(long productId) {
        return stored.containsKey(productId);
    }

    private ProductSku withId(ProductSku sku) {
        return sku.id() != ProductSku.UNSAVED_ID ? sku : ProductSku.rehydrate(
                skuSequence.incrementAndGet(), sku.skuCode(), sku.displayName(), sku.pricing(),
                sku.stockQuantity(), sku.position(), sku.isActive(), sku.imageUrl());
    }

    private static PageResult<Product> page(List<Product> matched, PageWindow window) {
        return PageResult.of(matched, window, matched.size());
    }

    @Override
    public Map<Long, String> findTitles(java.util.Collection<Long> productIds) {
        if (productIds == null || productIds.isEmpty()) return Map.of();
        Map<Long, String> titles = new LinkedHashMap<>();
        // 与 JPA 实现同口径：不论状态
        for (Product product : stored.values()) {
            if (productIds.contains(product.id())) titles.put(product.id(), product.listing().title());
        }
        return titles;
    }

    @Override
    public Map<Long, ProductBrief> findBriefs(java.util.Collection<Long> productIds) {
        if (productIds == null || productIds.isEmpty()) return Map.of();
        Map<Long, ProductBrief> briefs = new LinkedHashMap<>();
        for (Product product : stored.values()) {
            if (productIds.contains(product.id())) {
                briefs.put(product.id(), new ProductBrief(product.listing().title(), product.listing().coverUrl()));
            }
        }
        return briefs;
    }

    @Override
    public boolean isListed(long productId) {
        Product product = stored.get(productId);
        return product != null && product.status() == ProductStatus.LISTED;
    }
}
