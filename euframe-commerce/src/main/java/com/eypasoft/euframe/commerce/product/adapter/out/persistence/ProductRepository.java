package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;

/**
 * Spring Data 仓储。只被同包的适配器调用，Spring Data 类型不会越过适配器边界。
 *
 * <p>各查询的排序键都与 V52 建的索引对齐，避免数据库额外排序：
 * {@code idx_product_merchant}、{@code idx_product_review_queue}、{@code idx_product_storefront}。</p>
 */
interface ProductRepository extends JpaRepository<ProductEntity, Long> {

    Page<ProductEntity> findByMerchantIdOrderByIdDesc(Long merchantId, Pageable pageable);

    Page<ProductEntity> findByMerchantIdAndStatusOrderByIdDesc(Long merchantId, String status, Pageable pageable);

    /** 审核队列按提交顺序处理。 */
    Page<ProductEntity> findByStatusOrderByCreatedAtAscIdAsc(String status, Pageable pageable);

    /** 走 idx_product_review_queue 索引计数。 */
    long countByStatus(String status);

    /** 走 idx_product_merchant 索引统计指定商户在某状态下的商品数量。 */
    long countByMerchantIdAndStatus(Long merchantId, String status);

    @Query("SELECT COUNT(p) > 0 FROM ProductEntity p WHERE p.id = :id AND p.status = :status" + ACTIVE_SHOP)
    boolean existsByIdAndStatus(@Param("id") Long id, @Param("status") String status);

    /** 按 id 批量取某状态的商品：「我收藏的商品」先拿到一串 id，再一次取回详情。 */
    @Query("SELECT p FROM ProductEntity p WHERE p.id IN :ids AND p.status = :status" + ACTIVE_SHOP)
    List<ProductEntity> findByIdInAndStatus(@Param("ids") Collection<Long> ids, @Param("status") String status);

    /**
     * 货架只摆营业中的店的商品：店铺被平台暂停或关闭，商品各自的状态不动（恢复营业就原样回来），
     * 但不再出现在货架与联想里。按店铺主键探测，每件商品一次索引查找。
     */
    String ACTIVE_SHOP = " AND EXISTS (SELECT 1 FROM MerchantEntity m WHERE m.id = p.merchantId AND m.status = 'ACTIVE')";

    @Query("SELECT p FROM ProductEntity p WHERE p.status = 'LISTED'" + ACTIVE_SHOP
            + " AND EXISTS (SELECT 1 FROM ProductSkuEntity s WHERE s.productId = p.id AND s.active = true"
            + " AND (s.stockQuantity IS NULL OR s.stockQuantity > 0)) ORDER BY p.listedAt DESC, p.id DESC")
    List<ProductEntity> findAvailableLatest(Pageable pageable);

    @Query("SELECT p.id FROM ProductEntity p WHERE p.status = 'LISTED'" + ACTIVE_SHOP
            + " AND EXISTS (SELECT 1 FROM ProductSkuEntity s WHERE s.productId = p.id AND s.active = true"
            + " AND (s.stockQuantity IS NULL OR s.stockQuantity > 0)) ORDER BY p.listedAt DESC, p.id DESC")
    List<Long> findAvailableLatestIds(Pageable pageable);

    /** 分类和商品均先过滤，再按根分类分组限额；避免逐类读取整个商品目录。 */
    @Query(value = """
            WITH available AS (
                SELECT p.id, p.listed_at, root.id AS category_id, root.position AS category_position
                FROM commerce.product p
                JOIN commerce.merchant m ON m.id = p.merchant_id AND m.status = 'ACTIVE'
                JOIN commerce.product_category assigned ON assigned.id = p.category_id AND assigned.is_active
                JOIN commerce.product_category root ON root.id = coalesce(assigned.parent_id, assigned.id)
                    AND root.is_active AND root.parent_id IS NULL
                WHERE p.status = 'LISTED' AND EXISTS (
                    SELECT 1 FROM commerce.product_sku s WHERE s.product_id = p.id AND s.is_active
                        AND (s.stock_quantity IS NULL OR s.stock_quantity > 0)
                )
            ), selected_categories AS (
                SELECT category_id, category_position FROM available GROUP BY category_id, category_position
                ORDER BY category_position, category_id LIMIT :categoryLimit
            ), ranked AS (
                SELECT a.*, row_number() OVER (PARTITION BY a.category_id ORDER BY a.listed_at DESC, a.id DESC) AS ordinal
                FROM available a JOIN selected_categories c USING (category_id)
            )
            SELECT category_id AS "categoryId", id AS "productId"
            FROM ranked WHERE ordinal <= :productLimit ORDER BY category_position, category_id, ordinal
            """, nativeQuery = true)
    List<CategoryPreviewProduct> findCategoryPreviews(@Param("categoryLimit") int categoryLimit, @Param("productLimit") int productLimit);

    interface CategoryPreviewProduct {
        Long getCategoryId();
        Long getProductId();
    }

    /**
     * 店面规格级筛选条件：在同一个在售规格上同时满足有货、货币类型与价格区间，
     * 避免现金价与积分价混比，也避免「A 规格在价位内但售罄、B 规格有货但超价位」误命中。
     */
    String STOREFRONT_SKU_FILTER = " AND (:applySkuFilter = false OR EXISTS ("
            + "SELECT 1 FROM ProductSkuEntity s WHERE s.productId = p.id AND s.active = true"
            + " AND (:inStockOnly = false OR s.stockQuantity IS NULL OR s.stockQuantity > 0)"
            + " AND ((:currencyType IS NULL"
            + " AND (:minCashPrice IS NULL OR s.priceAmount >= :minCashPrice)"
            + " AND (:maxCashPrice IS NULL OR s.priceAmount <= :maxCashPrice))"
            + " OR (:currencyType = 'CASH' AND s.priceAmount IS NOT NULL"
            + " AND (:minCashPrice IS NULL OR s.priceAmount >= :minCashPrice)"
            + " AND (:maxCashPrice IS NULL OR s.priceAmount <= :maxCashPrice))"
            + " OR (:currencyType = 'POINTS' AND s.pricePoints IS NOT NULL"
            + " AND (:minPointsPrice IS NULL OR s.pricePoints >= :minPointsPrice)"
            + " AND (:maxPointsPrice IS NULL OR s.pricePoints <= :maxPointsPrice)))))";

    /**
     * 店面各排序查询共用的可见性过滤条件。
     *
     * <p>keyword 已由适配器转义并加入匹配通配符。</p>
     */
    String STOREFRONT_WHERE = " WHERE p.status = :status" + ACTIVE_SHOP
            + " AND (:merchantId IS NULL OR p.merchantId = :merchantId)"
            + " AND (:categoryIds IS NULL OR p.categoryId IN :categoryIds)"
            + " AND (:keyword IS NULL OR LOWER(p.title) LIKE :keyword ESCAPE '\\'"
            + " OR LOWER(p.subtitle) LIKE :keyword ESCAPE '\\')"
            + STOREFRONT_SKU_FILTER;

    /**
     * 价格排序键：在售规格的最低现金价。纯积分商品（子查询得 NULL）靠 NULLS LAST 沉底——
     * 现金与积分没有汇率，「39.9 元」和「500 积分」不该被排在一起比大小。
     */
    String MIN_CASH_PRICE = "(SELECT MIN(s.priceAmount) FROM ProductSkuEntity s"
            + " WHERE s.productId = p.id AND s.active = true)";

    /** 积分口径的价格排序键：在售规格的最低积分价。无积分定价的商品靠 NULLS LAST 沉底。 */
    String MIN_POINTS_PRICE = "(SELECT MIN(s.pricePoints) FROM ProductSkuEntity s"
            + " WHERE s.productId = p.id AND s.active = true)";

    /** 店面按最新上架时间倒序分页，对齐 {@code idx_product_listed_latest} 与 {@code idx_product_category_listed_latest}。 */
    @Query("SELECT p FROM ProductEntity p" + STOREFRONT_WHERE + " ORDER BY p.listedAt DESC, p.id DESC")
    Page<ProductEntity> findListedLatest(@Param("status") String status,
                                         @Param("merchantId") Long merchantId,
                                         @Param("categoryIds") List<Long> categoryIds,
                                         @Param("keyword") String keyword,
                                         @Param("applySkuFilter") boolean applySkuFilter,
                                         @Param("currencyType") String currencyType,
                                         @Param("minCashPrice") BigDecimal minCashPrice,
                                         @Param("maxCashPrice") BigDecimal maxCashPrice,
                                         @Param("minPointsPrice") Long minPointsPrice,
                                         @Param("maxPointsPrice") Long maxPointsPrice,
                                         @Param("inStockOnly") boolean inStockOnly,
                                         Pageable pageable);

    /**
     * 店面：按现金起价从低到高。
     *
     * <p>模糊匹配不走索引、价格排序键是逐行子查询：商品是百级量级的运营数据，
     * 全表扫一遍换来查询逻辑一眼可读。量级上去后再考虑物化 min_price 列。</p>
     */
    @Query("SELECT p FROM ProductEntity p" + STOREFRONT_WHERE
            + " ORDER BY " + MIN_CASH_PRICE + " ASC NULLS LAST, p.id")
    Page<ProductEntity> findListedByPriceAsc(@Param("status") String status,
                                             @Param("merchantId") Long merchantId,
                                             @Param("categoryIds") List<Long> categoryIds,
                                             @Param("keyword") String keyword,
                                             @Param("applySkuFilter") boolean applySkuFilter,
                                             @Param("currencyType") String currencyType,
                                             @Param("minCashPrice") BigDecimal minCashPrice,
                                             @Param("maxCashPrice") BigDecimal maxCashPrice,
                                             @Param("minPointsPrice") Long minPointsPrice,
                                             @Param("maxPointsPrice") Long maxPointsPrice,
                                             @Param("inStockOnly") boolean inStockOnly,
                                             Pageable pageable);

    /** 卡片列表投影的 SELECT 子句，跳过无界 description 与 videoUrl 等详情列。 */
    String CARD_SELECT = "SELECT p.id AS id, p.merchantId AS merchantId, p.categoryId AS categoryId,"
            + " p.title AS title, p.subtitle AS subtitle, p.coverUrl AS coverUrl, p.listedAt AS listedAt"
            + " FROM ProductEntity p";

    /** 店面：按现金起价从高到低。纯积分商品同样沉底，而不是排在最前。 */
    @Query("SELECT p FROM ProductEntity p" + STOREFRONT_WHERE
            + " ORDER BY " + MIN_CASH_PRICE + " DESC NULLS LAST, p.id")
    Page<ProductEntity> findListedByPriceDesc(@Param("status") String status,
                                              @Param("merchantId") Long merchantId,
                                              @Param("categoryIds") List<Long> categoryIds,
                                              @Param("keyword") String keyword,
                                              @Param("applySkuFilter") boolean applySkuFilter,
                                              @Param("currencyType") String currencyType,
                                              @Param("minCashPrice") BigDecimal minCashPrice,
                                              @Param("maxCashPrice") BigDecimal maxCashPrice,
                                              @Param("minPointsPrice") Long minPointsPrice,
                                              @Param("maxPointsPrice") Long maxPointsPrice,
                                              @Param("inStockOnly") boolean inStockOnly,
                                              Pageable pageable);

    /** 店面：按积分起价从低到高。 */
    @Query("SELECT p FROM ProductEntity p" + STOREFRONT_WHERE
            + " ORDER BY " + MIN_POINTS_PRICE + " ASC NULLS LAST, p.id")
    Page<ProductEntity> findListedByPointsPriceAsc(@Param("status") String status,
                                                   @Param("merchantId") Long merchantId,
                                                   @Param("categoryIds") List<Long> categoryIds,
                                                   @Param("keyword") String keyword,
                                                   @Param("applySkuFilter") boolean applySkuFilter,
                                                   @Param("currencyType") String currencyType,
                                                   @Param("minCashPrice") BigDecimal minCashPrice,
                                                   @Param("maxCashPrice") BigDecimal maxCashPrice,
                                                   @Param("minPointsPrice") Long minPointsPrice,
                                                   @Param("maxPointsPrice") Long maxPointsPrice,
                                                   @Param("inStockOnly") boolean inStockOnly,
                                                   Pageable pageable);

    /** 店面：按积分起价从高到低。 */
    @Query("SELECT p FROM ProductEntity p" + STOREFRONT_WHERE
            + " ORDER BY " + MIN_POINTS_PRICE + " DESC NULLS LAST, p.id")
    Page<ProductEntity> findListedByPointsPriceDesc(@Param("status") String status,
                                                    @Param("merchantId") Long merchantId,
                                                    @Param("categoryIds") List<Long> categoryIds,
                                                    @Param("keyword") String keyword,
                                                    @Param("applySkuFilter") boolean applySkuFilter,
                                                    @Param("currencyType") String currencyType,
                                                    @Param("minCashPrice") BigDecimal minCashPrice,
                                                    @Param("maxCashPrice") BigDecimal maxCashPrice,
                                                    @Param("minPointsPrice") Long minPointsPrice,
                                                    @Param("maxPointsPrice") Long maxPointsPrice,
                                                    @Param("inStockOnly") boolean inStockOnly,
                                                    Pageable pageable);

    /** 店面卡片分页：最新上架倒序。 */
    @Query(value = CARD_SELECT + STOREFRONT_WHERE + " ORDER BY p.listedAt DESC, p.id DESC",
            countQuery = "SELECT COUNT(p) FROM ProductEntity p" + STOREFRONT_WHERE)
    Page<ProductCardRow> findListedCardsLatest(@Param("status") String status,
                                               @Param("merchantId") Long merchantId,
                                               @Param("categoryIds") List<Long> categoryIds,
                                               @Param("keyword") String keyword,
                                               @Param("applySkuFilter") boolean applySkuFilter,
                                               @Param("currencyType") String currencyType,
                                               @Param("minCashPrice") BigDecimal minCashPrice,
                                               @Param("maxCashPrice") BigDecimal maxCashPrice,
                                               @Param("minPointsPrice") Long minPointsPrice,
                                               @Param("maxPointsPrice") Long maxPointsPrice,
                                               @Param("inStockOnly") boolean inStockOnly,
                                               Pageable pageable);

    /** 店面卡片分页：现金起价从低到高，纯积分沉底。 */
    @Query(value = CARD_SELECT + STOREFRONT_WHERE + " ORDER BY " + MIN_CASH_PRICE + " ASC NULLS LAST, p.id",
            countQuery = "SELECT COUNT(p) FROM ProductEntity p" + STOREFRONT_WHERE)
    Page<ProductCardRow> findListedCardsByPriceAsc(@Param("status") String status,
                                                   @Param("merchantId") Long merchantId,
                                                   @Param("categoryIds") List<Long> categoryIds,
                                                   @Param("keyword") String keyword,
                                                   @Param("applySkuFilter") boolean applySkuFilter,
                                                   @Param("currencyType") String currencyType,
                                                   @Param("minCashPrice") BigDecimal minCashPrice,
                                                   @Param("maxCashPrice") BigDecimal maxCashPrice,
                                                   @Param("minPointsPrice") Long minPointsPrice,
                                                   @Param("maxPointsPrice") Long maxPointsPrice,
                                                   @Param("inStockOnly") boolean inStockOnly,
                                                   Pageable pageable);

    /** 店面卡片分页：现金起价从高到低，纯积分沉底。 */
    @Query(value = CARD_SELECT + STOREFRONT_WHERE + " ORDER BY " + MIN_CASH_PRICE + " DESC NULLS LAST, p.id",
            countQuery = "SELECT COUNT(p) FROM ProductEntity p" + STOREFRONT_WHERE)
    Page<ProductCardRow> findListedCardsByPriceDesc(@Param("status") String status,
                                                    @Param("merchantId") Long merchantId,
                                                    @Param("categoryIds") List<Long> categoryIds,
                                                    @Param("keyword") String keyword,
                                                    @Param("applySkuFilter") boolean applySkuFilter,
                                                    @Param("currencyType") String currencyType,
                                                    @Param("minCashPrice") BigDecimal minCashPrice,
                                                    @Param("maxCashPrice") BigDecimal maxCashPrice,
                                                    @Param("minPointsPrice") Long minPointsPrice,
                                                    @Param("maxPointsPrice") Long maxPointsPrice,
                                                    @Param("inStockOnly") boolean inStockOnly,
                                                    Pageable pageable);

    /** 店面卡片分页：积分起价从低到高。 */
    @Query(value = CARD_SELECT + STOREFRONT_WHERE + " ORDER BY " + MIN_POINTS_PRICE + " ASC NULLS LAST, p.id",
            countQuery = "SELECT COUNT(p) FROM ProductEntity p" + STOREFRONT_WHERE)
    Page<ProductCardRow> findListedCardsByPointsPriceAsc(@Param("status") String status,
                                                         @Param("merchantId") Long merchantId,
                                                         @Param("categoryIds") List<Long> categoryIds,
                                                         @Param("keyword") String keyword,
                                                         @Param("applySkuFilter") boolean applySkuFilter,
                                                         @Param("currencyType") String currencyType,
                                                         @Param("minCashPrice") BigDecimal minCashPrice,
                                                         @Param("maxCashPrice") BigDecimal maxCashPrice,
                                                         @Param("minPointsPrice") Long minPointsPrice,
                                                         @Param("maxPointsPrice") Long maxPointsPrice,
                                                         @Param("inStockOnly") boolean inStockOnly,
                                                         Pageable pageable);

    /** 店面卡片分页：积分起价从高到低。 */
    @Query(value = CARD_SELECT + STOREFRONT_WHERE + " ORDER BY " + MIN_POINTS_PRICE + " DESC NULLS LAST, p.id",
            countQuery = "SELECT COUNT(p) FROM ProductEntity p" + STOREFRONT_WHERE)
    Page<ProductCardRow> findListedCardsByPointsPriceDesc(@Param("status") String status,
                                                          @Param("merchantId") Long merchantId,
                                                          @Param("categoryIds") List<Long> categoryIds,
                                                          @Param("keyword") String keyword,
                                                          @Param("applySkuFilter") boolean applySkuFilter,
                                                          @Param("currencyType") String currencyType,
                                                          @Param("minCashPrice") BigDecimal minCashPrice,
                                                          @Param("maxCashPrice") BigDecimal maxCashPrice,
                                                          @Param("minPointsPrice") Long minPointsPrice,
                                                          @Param("maxPointsPrice") Long maxPointsPrice,
                                                          @Param("inStockOnly") boolean inStockOnly,
                                                          Pageable pageable);

    /** 按 id 批量取某状态的商品卡片行，供首页导购一次查齐。 */
    @Query(CARD_SELECT + " WHERE p.id IN :ids AND p.status = :status" + ACTIVE_SHOP)
    List<ProductCardRow> findCardsByIdInAndStatus(@Param("ids") Collection<Long> ids, @Param("status") String status);

    /**
     * 顶栏搜索联想：仅投影在售商品标题单列，避免加载完整商品聚合与图册规格关联。
     * 仅匹配标题而不匹配副标题，保证返回的联想词与用户输入具备直观字面对应关系。
     */
    @Query("SELECT p.title FROM ProductEntity p"
            + " WHERE p.status = :status" + ACTIVE_SHOP + " AND LOWER(p.title) LIKE :keyword ESCAPE '\\'"
            + " ORDER BY p.listedAt DESC, p.id DESC")
    List<String> suggestListedTitles(@Param("status") String status,
                                     @Param("keyword") String keyword, Pageable pageable);

    /** 仅投影商品主键与标题，供管理后台评价列表轻量关联商品名称。 */
    @Query("SELECT p.id AS id, p.title AS title FROM ProductEntity p WHERE p.id IN :ids")
    List<ProductTitle> findTitlesByIdIn(@Param("ids") Collection<Long> ids);

    @Query("SELECT p.id AS id, p.title AS title, p.coverUrl AS coverUrl FROM ProductEntity p WHERE p.id IN :ids")
    List<ProductBriefRow> findBriefsByIdIn(@Param("ids") Collection<Long> ids);

    /** {@link #findTitlesByIdIn} 的投影。 */
    interface ProductTitle {
        Long getId();

        String getTitle();
    }

    /** {@link #findBriefsByIdIn} 的投影。 */
    interface ProductBriefRow {
        Long getId();

        String getTitle();

        String getCoverUrl();
    }

    /** 店面卡片轻量投影。 */
    interface ProductCardRow {
        Long getId();

        Long getMerchantId();

        Long getCategoryId();

        String getTitle();

        String getSubtitle();

        String getCoverUrl();

        Instant getListedAt();
    }
}
