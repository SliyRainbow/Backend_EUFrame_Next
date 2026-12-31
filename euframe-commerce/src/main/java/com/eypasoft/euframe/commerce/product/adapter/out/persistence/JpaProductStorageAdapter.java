package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import com.eypasoft.euframe.commerce.product.application.port.out.PurchaseSku;

import com.eypasoft.euframe.commerce.domain.ProductStatus;
import com.eypasoft.euframe.commerce.product.application.StorefrontFilter;
import com.eypasoft.euframe.commerce.product.application.StorefrontSort;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductPersistencePort;
import com.eypasoft.euframe.commerce.product.domain.Product;
import com.eypasoft.euframe.commerce.product.domain.ProductListing;
import com.eypasoft.euframe.commerce.product.domain.ProductMedia;
import com.eypasoft.euframe.commerce.product.domain.ProductSku;
import com.eypasoft.euframe.commerce.product.domain.SkuPricing;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 商品存储端口的 JPA 实现。
 *
 * <p>职责只有三件：实体与聚合互转、把领域分页翻译成 Spring Data 分页、
 * 按聚合当前的规格列表对数据库做增删改的 diff。任何业务判断都属于聚合，不在这里。</p>
 *
 * <p>列表查询一律<strong>批量</strong>装配规格（一次 {@code IN} 查询），
 * 逐件查会在商品列表页退化成 N+1。</p>
 */
@Component
class JpaProductStorageAdapter implements ProductPersistencePort {

    private final ProductRepository products;
    private final ProductSkuRepository skus;
    private final ProductImageRepository images;
    private final ProductAttributeRepository attributes;
    private final Clock clock;
    private final NamedParameterJdbcTemplate purchaseJdbc;

    @Autowired
    JpaProductStorageAdapter(ProductRepository products, ProductSkuRepository skus,
                             ProductImageRepository images, ProductAttributeRepository attributes,
                             NamedParameterJdbcTemplate purchaseJdbc) {
        this(products, skus, images, attributes, Clock.systemUTC(), purchaseJdbc);
    }

    JpaProductStorageAdapter(ProductRepository products, ProductSkuRepository skus,
                             ProductImageRepository images, ProductAttributeRepository attributes,
                             Clock clock, NamedParameterJdbcTemplate purchaseJdbc) {
        this.products = products;
        this.skus = skus;
        this.images = images;
        this.attributes = attributes;
        this.clock = clock;
        this.purchaseJdbc = purchaseJdbc;
    }

    @Override
    public Product save(Product product) {
        ProductEntity entity = product.id() == Product.UNSAVED_ID
                ? new ProductEntity(product.merchantId(), product.status().name())
                : loadForUpdate(product.id());
        applyMutableState(entity, product);
        entity.setUpdatedAt(clock.instant());
        ProductEntity saved = products.save(entity);
        ProductMedia media = replaceMedia(saved.getId(), product.media());
        return toDomain(saved, syncSkus(saved.getId(), product.skus()), media);
    }

    @Override
    public Optional<Product> findById(long productId) {
        return products.findById(productId)
                .map(entity -> toDomain(entity,
                        skus.findByProductIdOrderByPositionAscIdAsc(entity.getId()),
                        loadMedia(entity)));
    }

    @Override
    public Optional<Product> findBySkuId(long skuId) {
        return skus.findById(skuId)
                .map(ProductSkuEntity::getProductId)
                .flatMap(this::findById);
    }

    @Override
    public Map<Long, PurchaseSku> findPurchaseSkus(Collection<Long> skuIds) {
        if (skuIds.isEmpty()) return Map.of();
        var rows = purchaseJdbc.query("""
                SELECT p.id AS product_id, p.merchant_id, p.status, p.title, p.cover_url,
                       COALESCE(NULLIF(btrim(s.image_url), ''), NULLIF(btrim(p.cover_url), ''),
                           (SELECT image_url FROM commerce.product_image image WHERE image.product_id = p.id
                            ORDER BY image.sort_order, image.id LIMIT 1)) AS snapshot_image,
                       s.id, s.sku_code, s.display_name, s.price_amount, s.price_points, s.original_amount,
                       s.stock_quantity, s.position, s.is_active, s.image_url
                FROM commerce.product_sku s JOIN commerce.product p ON p.id = s.product_id
                WHERE s.id IN (:ids)
                """, Map.of("ids", skuIds), (rs, row) -> new PurchaseSku(
                rs.getLong("product_id"), rs.getLong("merchant_id"), ProductStatus.valueOf(rs.getString("status")),
                rs.getString("title"), rs.getString("cover_url"), rs.getString("snapshot_image"),
                ProductSku.rehydrate(rs.getLong("id"), rs.getString("sku_code"), rs.getString("display_name"),
                        new SkuPricing(rs.getBigDecimal("price_amount"), rs.getObject("price_points", Long.class),
                                rs.getBigDecimal("original_amount")), rs.getObject("stock_quantity", Integer.class),
                        rs.getInt("position"), rs.getBoolean("is_active"), rs.getString("image_url"))));
        return rows.stream().collect(Collectors.toMap(value -> value.sku().id(), java.util.function.Function.identity()));
    }

    @Override
    public PageResult<Product> findByMerchant(long merchantId, ProductStatus status, PageWindow window) {
        PageRequest request = PageRequest.of(window.number(), window.size());
        Page<ProductEntity> page = status == null
                ? products.findByMerchantIdOrderByIdDesc(merchantId, request)
                : products.findByMerchantIdAndStatusOrderByIdDesc(merchantId, status.name(), request);
        return toPage(page, window);
    }

    @Override
    public PageResult<Product> findByStatus(ProductStatus status, PageWindow window) {
        return toPage(products.findByStatusOrderByCreatedAtAscIdAsc(
                status.name(), PageRequest.of(window.number(), window.size())), window);
    }

    @Override
    public long countByStatus(ProductStatus status) {
        return products.countByStatus(java.util.Objects.requireNonNull(status, "status").name());
    }

    @Override
    public long countByMerchantAndStatus(long merchantId, ProductStatus status) {
        return products.countByMerchantIdAndStatus(merchantId, java.util.Objects.requireNonNull(status, "status").name());
    }

    @Override
    public PageResult<Product> findListed(Long merchantId, List<Long> categoryIds, String keyword, StorefrontSort sort,
                                          StorefrontFilter filter, PageWindow window) {
        StorefrontFilter effective = filter == null ? StorefrontFilter.NONE : filter;
        if (effective.minPointsExceedsLongMax()) return PageResult.of(List.of(), window, 0);
        PageRequest request = PageRequest.of(window.number(), window.size());
        String listed = ProductStatus.LISTED.name();
        // 空列表与 null 同义（不限分类）；IN () 在部分数据库上是语法错误，统一归一成 null
        List<Long> categoryFilter = categoryIds == null || categoryIds.isEmpty() ? null : categoryIds;
        String pattern = toLikePattern(keyword);
        boolean applySkuFilter = effective.hasSkuPredicates();
        String currencyType = effective.currencyType() == null ? null : effective.currencyType().name();
        BigDecimal minCashPrice = effective.isPointsPricing() ? null : effective.minPrice();
        BigDecimal maxCashPrice = effective.isPointsPricing() ? null : effective.maxPrice();
        Long minPointsPrice = effective.minPointsBound();
        Long maxPointsPrice = effective.maxPointsBound();
        boolean inStockOnly = effective.inStockOnly();
        Page<ProductEntity> page = switch (sort) {
            case LATEST -> products.findListedLatest(listed, merchantId, categoryFilter, pattern, applySkuFilter,
                    currencyType, minCashPrice, maxCashPrice, minPointsPrice, maxPointsPrice, inStockOnly, request);
            case PRICE_ASC -> effective.isPointsPricing()
                    ? products.findListedByPointsPriceAsc(listed, merchantId, categoryFilter, pattern, applySkuFilter,
                            currencyType, minCashPrice, maxCashPrice, minPointsPrice, maxPointsPrice, inStockOnly, request)
                    : products.findListedByPriceAsc(listed, merchantId, categoryFilter, pattern, applySkuFilter,
                            currencyType, minCashPrice, maxCashPrice, minPointsPrice, maxPointsPrice, inStockOnly, request);
            case PRICE_DESC -> effective.isPointsPricing()
                    ? products.findListedByPointsPriceDesc(listed, merchantId, categoryFilter, pattern, applySkuFilter,
                            currencyType, minCashPrice, maxCashPrice, minPointsPrice, maxPointsPrice, inStockOnly, request)
                    : products.findListedByPriceDesc(listed, merchantId, categoryFilter, pattern, applySkuFilter,
                            currencyType, minCashPrice, maxCashPrice, minPointsPrice, maxPointsPrice, inStockOnly, request);
        };
        return toPage(page, window);
    }

    @Override
    public PageResult<ProductCard> findListedCards(Long merchantId, List<Long> categoryIds, String keyword,
                                                   StorefrontSort sort, StorefrontFilter filter, PageWindow window) {
        StorefrontFilter effective = filter == null ? StorefrontFilter.NONE : filter;
        if (effective.minPointsExceedsLongMax()) return PageResult.of(List.of(), window, 0);
        PageRequest request = PageRequest.of(window.number(), window.size());
        String listed = ProductStatus.LISTED.name();
        List<Long> categoryFilter = categoryIds == null || categoryIds.isEmpty() ? null : categoryIds;
        String pattern = toLikePattern(keyword);
        boolean applySkuFilter = effective.hasSkuPredicates();
        String currencyType = effective.currencyType() == null ? null : effective.currencyType().name();
        BigDecimal minCashPrice = effective.isPointsPricing() ? null : effective.minPrice();
        BigDecimal maxCashPrice = effective.isPointsPricing() ? null : effective.maxPrice();
        Long minPointsPrice = effective.minPointsBound();
        Long maxPointsPrice = effective.maxPointsBound();
        boolean inStockOnly = effective.inStockOnly();
        Page<ProductRepository.ProductCardRow> page = switch (sort) {
            case LATEST -> products.findListedCardsLatest(listed, merchantId, categoryFilter, pattern, applySkuFilter,
                    currencyType, minCashPrice, maxCashPrice, minPointsPrice, maxPointsPrice, inStockOnly, request);
            case PRICE_ASC -> effective.isPointsPricing()
                    ? products.findListedCardsByPointsPriceAsc(listed, merchantId, categoryFilter, pattern, applySkuFilter,
                            currencyType, minCashPrice, maxCashPrice, minPointsPrice, maxPointsPrice, inStockOnly, request)
                    : products.findListedCardsByPriceAsc(listed, merchantId, categoryFilter, pattern, applySkuFilter,
                            currencyType, minCashPrice, maxCashPrice, minPointsPrice, maxPointsPrice, inStockOnly, request);
            case PRICE_DESC -> effective.isPointsPricing()
                    ? products.findListedCardsByPointsPriceDesc(listed, merchantId, categoryFilter, pattern, applySkuFilter,
                            currencyType, minCashPrice, maxCashPrice, minPointsPrice, maxPointsPrice, inStockOnly, request)
                    : products.findListedCardsByPriceDesc(listed, merchantId, categoryFilter, pattern, applySkuFilter,
                            currencyType, minCashPrice, maxCashPrice, minPointsPrice, maxPointsPrice, inStockOnly, request);
        };
        return PageResult.of(toCardBatch(page.getContent()), window, page.getTotalElements());
    }

    @Override
    public List<String> suggestListedTitles(String keyword, int limit) {
        String pattern = toLikePattern(keyword);
        // 空关键词不该退化成"列出全部在售商品"——那不是联想，是把货架倒进下拉框
        if (pattern == null || limit <= 0) return List.of();
        return products.suggestListedTitles(ProductStatus.LISTED.name(), pattern,
                PageRequest.of(0, limit));
    }

    @Override
    public Map<Long, String> findTitles(Collection<Long> productIds) {
        if (productIds == null || productIds.isEmpty()) return Map.of();
        return products.findTitlesByIdIn(productIds).stream()
                .collect(Collectors.toUnmodifiableMap(
                        ProductRepository.ProductTitle::getId, ProductRepository.ProductTitle::getTitle));
    }

    @Override
    public Map<Long, ProductBrief> findBriefs(Collection<Long> productIds) {
        if (productIds == null || productIds.isEmpty()) return Map.of();
        return products.findBriefsByIdIn(productIds).stream()
                .collect(Collectors.toUnmodifiableMap(
                        ProductRepository.ProductBriefRow::getId,
                        row -> new ProductBrief(row.getTitle(), row.getCoverUrl())
                ));
    }

    @Override
    public boolean isListed(long productId) {
        return products.existsByIdAndStatus(productId, ProductStatus.LISTED.name());
    }

    @Override
    public List<Product> findListedByIds(Collection<Long> productIds) {
        if (productIds == null || productIds.isEmpty()) return List.of();
        return toDomainBatch(products.findByIdInAndStatus(productIds, ProductStatus.LISTED.name()));
    }

    @Override
    public List<Product> findAvailableLatest(int limit) {
        return limit <= 0 ? List.of() : toDomainBatch(products.findAvailableLatest(PageRequest.of(0, limit)));
    }

    @Override
    public List<Long> findAvailableLatestIds(int limit) {
        return limit <= 0 ? List.of() : products.findAvailableLatestIds(PageRequest.of(0, limit));
    }

    @Override
    public List<ProductCard> findListedCardsByIds(Collection<Long> productIds) {
        if (productIds == null || productIds.isEmpty()) return List.of();
        return toCardBatch(products.findCardsByIdInAndStatus(productIds, ProductStatus.LISTED.name()));
    }

    @Override
    public List<CategoryPreview> findCategoryPreviews(int categoryLimit, int productsPerCategory) {
        if (categoryLimit <= 0 || productsPerCategory <= 0) return List.of();
        Map<Long, List<Long>> selected = new java.util.LinkedHashMap<>();
        for (var row : products.findCategoryPreviews(categoryLimit, productsPerCategory)) {
            selected.computeIfAbsent(row.getCategoryId(), ignored -> new ArrayList<>()).add(row.getProductId());
        }
        return selected.entrySet().stream().map(entry -> new CategoryPreview(entry.getKey(), entry.getValue())).toList();
    }

    /**
     * 把用户关键词拼成 LIKE 模式：trim、转小写（查询侧对标题/副标题 LOWER 过）、
     * 转义 % _ \ 三个特殊字符后两侧包 %。不转义的话，搜「100%」里的 % 会被当成
     * 通配符，命中所有带数字的标题。
     */
    private static String toLikePattern(String keyword) {
        if (keyword == null) return null;
        String trimmed = keyword.trim();
        if (trimmed.isEmpty()) return null;
        String escaped = trimmed.toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
        return "%" + escaped + "%";
    }

    @Override
    public void deleteById(long productId) {
        images.deleteByProductId(productId);
        attributes.deleteByProductId(productId);
        skus.deleteByProductId(productId);
        products.deleteById(productId);
    }

    /**
     * 让数据库里的规格与聚合当前持有的那份对齐。
     *
     * <p>新规格（id 为 {@link ProductSku#UNSAVED_ID}）插入，已有的更新，
     * 聚合里已不存在的删除。三件事必须在同一个事务内完成——只做一半会留下
     * "商品已上架但规格还是旧的"这种买家可见的中间态。</p>
     */
    private List<ProductSkuEntity> syncSkus(Long productId, List<ProductSku> desired) {
        Map<Long, ProductSkuEntity> existing = skus.findByProductIdOrderByPositionAscIdAsc(productId)
                .stream().collect(Collectors.toMap(ProductSkuEntity::getId, Function.identity()));

        List<ProductSkuEntity> upserts = new ArrayList<>(desired.size());
        Set<Long> retained = new HashSet<>();
        for (ProductSku sku : desired) {
            ProductSkuEntity entity;
            if (sku.id() == ProductSku.UNSAVED_ID) {
                entity = new ProductSkuEntity(productId);
            } else {
                entity = existing.get(sku.id());
                if (entity == null) {
                    // 聚合是调用方刚读出来的；此刻对不上说明并发删除或传错 id，属于程序缺陷。
                    throw new IllegalStateException("sku disappeared before save: " + sku.id());
                }
                retained.add(sku.id());
            }
            applySkuState(entity, sku);
            entity.setUpdatedAt(clock.instant());
            upserts.add(entity);
        }

        List<ProductSkuEntity> removed = existing.values().stream()
                .filter(e -> !retained.contains(e.getId()))
                .toList();
        if (!removed.isEmpty()) {
            skus.deleteAll(removed);
            skus.flush();
        }

        return skus.saveAll(upserts);
    }

    private ProductEntity loadForUpdate(long productId) {
        return products.findById(productId).orElseThrow(() ->
                new IllegalStateException("product disappeared before save: " + productId));
    }

    private PageResult<Product> toPage(Page<ProductEntity> page, PageWindow window) {
        return PageResult.of(toDomainBatch(page.getContent()), window, page.getTotalElements());
    }

    /** 一次 IN 查询装配全部规格与图册/参数，而不是每件商品各查一次。 */
    private List<Product> toDomainBatch(List<ProductEntity> entities) {
        if (entities.isEmpty()) return List.of();
        List<Long> ids = entities.stream().map(ProductEntity::getId).toList();
        Map<Long, List<ProductSkuEntity>> bySkuOwner = skus.findByProductIdInOrderByPositionAscIdAsc(ids)
                .stream().collect(Collectors.groupingBy(ProductSkuEntity::getProductId));
        Map<Long, List<ProductImageEntity>> byImageOwner = images.findByProductIdInOrderBySortOrderAsc(ids)
                .stream().collect(Collectors.groupingBy(ProductImageEntity::getProductId));
        Map<Long, List<ProductAttributeEntity>> byAttributeOwner =
                attributes.findByProductIdInOrderBySortOrderAsc(ids)
                        .stream().collect(Collectors.groupingBy(ProductAttributeEntity::getProductId));
        return entities.stream()
                .map(entity -> toDomain(entity,
                        bySkuOwner.getOrDefault(entity.getId(), List.of()),
                        toMedia(entity.getVideoUrl(),
                                byImageOwner.getOrDefault(entity.getId(), List.of()),
                                byAttributeOwner.getOrDefault(entity.getId(), List.of()))))
                .toList();
    }

    /** 仅批量读取在售规格定价，不查询图册与参数表。 */
    private List<ProductCard> toCardBatch(List<ProductRepository.ProductCardRow> rows) {
        if (rows.isEmpty()) return List.of();
        List<Long> ids = rows.stream().map(ProductRepository.ProductCardRow::getId).toList();
        Map<Long, List<ActiveSkuPricing>> byOwner = skus.findActivePricingByProductIdIn(ids).stream()
                .collect(Collectors.groupingBy(
                        ProductSkuRepository.ActiveSkuPricingRow::getProductId,
                        Collectors.mapping(
                                row -> new ActiveSkuPricing(row.getPriceAmount(), row.getPricePoints(),
                                        row.getOriginalAmount(), row.getStockQuantity()),
                                Collectors.toList())));
        return rows.stream()
                .map(row -> new ProductCard(
                        row.getId(),
                        row.getMerchantId(),
                        row.getCategoryId(),
                        row.getTitle(),
                        row.getSubtitle(),
                        row.getCoverUrl(),
                        row.getListedAt(),
                        byOwner.getOrDefault(row.getId(), List.of())))
                .toList();
    }

    private ProductMedia loadMedia(ProductEntity entity) {
        return toMedia(entity.getVideoUrl(),
                images.findByProductIdOrderBySortOrderAsc(entity.getId()),
                attributes.findByProductIdOrderBySortOrderAsc(entity.getId()));
    }

    private static ProductMedia toMedia(String videoUrl,
                                        List<ProductImageEntity> imageRows,
                                        List<ProductAttributeEntity> attributeRows) {
        if (videoUrl == null && imageRows.isEmpty() && attributeRows.isEmpty()) return ProductMedia.empty();
        return new ProductMedia(
                videoUrl,
                imageRows.stream().map(ProductImageEntity::getImageUrl).toList(),
                attributeRows.stream()
                        .map(row -> new ProductMedia.ProductAttribute(row.getName(), row.getValue()))
                        .toList());
    }

    /**
     * 图册与参数整体替换，不做 SKU 那样的 diff。
     *
     * <p>差别在于有没有外部引用：SKU 的 id 被购物车与订单行记着，删了重建会让历史订单
     * 指向不存在的规格，所以必须逐条比对保号。图和参数没有任何东西引用它们的 id，
     * 而「重排 + 增删」在 diff 下要处理 {@code uk_*_order} 的瞬时冲突（把第 2 张移到第 1 张
     * 的位置时两行短暂同号），删了重插反而既简单又不会撞唯一约束。</p>
     *
     * <p>返回聚合归一后的 media（顺序即写入顺序），让调用方拿到的和落库的是同一份。</p>
     */
    private ProductMedia replaceMedia(Long productId, ProductMedia media) {
        images.deleteByProductId(productId);
        attributes.deleteByProductId(productId);
        // 同一事务里先删后插：不 flush 的话 Hibernate 可能把 INSERT 排在 DELETE 之前，
        // 撞上 uk_product_image_order。
        images.flush();
        attributes.flush();
        List<String> urls = media.imageUrls();
        for (int i = 0; i < urls.size(); i++) {
            images.save(new ProductImageEntity(productId, i, urls.get(i)));
        }
        List<ProductMedia.ProductAttribute> rows = media.attributes();
        for (int i = 0; i < rows.size(); i++) {
            attributes.save(new ProductAttributeEntity(productId, i, rows.get(i).name(), rows.get(i).value()));
        }
        return media;
    }

    /** merchantId 提交后即固定：换商户等于换了件商品。 */
    private static void applyMutableState(ProductEntity entity, Product product) {
        ProductListing listing = product.listing();
        entity.setCategoryId(listing.categoryId());
        entity.setTitle(listing.title());
        entity.setSubtitle(listing.subtitle());
        entity.setDescription(listing.description());
        entity.setCoverUrl(listing.coverUrl());
        entity.setVideoUrl(product.media().videoUrl());
        entity.setStatus(product.status().name());
        entity.setReviewerUserId(product.reviewerUserId());
        entity.setReviewNote(product.reviewNote());
        entity.setReviewedAt(product.reviewedAt());
        entity.setListedAt(product.listedAt());
    }

    private static void applySkuState(ProductSkuEntity entity, ProductSku sku) {
        SkuPricing pricing = sku.pricing();
        entity.setSkuCode(sku.skuCode());
        entity.setDisplayName(sku.displayName());
        entity.setImageUrl(sku.imageUrl());
        entity.setPriceAmount(pricing.amount());
        entity.setPricePoints(pricing.points());
        entity.setOriginalAmount(pricing.originalAmount());
        entity.setStockQuantity(sku.stockQuantity());
        entity.setPosition(sku.position());
        entity.setActive(sku.isActive());
    }

    private static Product toDomain(ProductEntity entity, List<ProductSkuEntity> skuEntities,
                                    ProductMedia media) {
        return Product.rehydrate(
                entity.getId(),
                entity.getMerchantId(),
                new ProductListing(entity.getTitle(), entity.getSubtitle(), entity.getDescription(),
                        entity.getCoverUrl(), entity.getCategoryId()),
                media,
                ProductStatus.valueOf(entity.getStatus()),
                entity.getReviewerUserId(),
                entity.getReviewNote(),
                entity.getReviewedAt(),
                entity.getListedAt(),
                skuEntities.stream().map(JpaProductStorageAdapter::toDomainSku).toList());
    }

    private static ProductSku toDomainSku(ProductSkuEntity entity) {
        return ProductSku.rehydrate(
                entity.getId(),
                entity.getSkuCode(),
                entity.getDisplayName(),
                new SkuPricing(entity.getPriceAmount(), entity.getPricePoints(), entity.getOriginalAmount()),
                entity.getStockQuantity(),
                entity.getPosition(),
                Boolean.TRUE.equals(entity.getActive()),
                entity.getImageUrl());
    }
}
