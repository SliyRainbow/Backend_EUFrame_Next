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

    @Query("SELECT p.id FROM ProductEntity p WHERE p.status = 'LISTED'" + ACTIVE_SHOP
            + " AND EXISTS (SELECT 1 FROM ProductSkuEntity s WHERE s.productId = p.id AND s.active = true"
            + " AND (s.stockQuantity IS NULL OR s.stockQuantity > 0)) ORDER BY p.listedAt DESC, p.id DESC")
    List<Long> findAvailableLatestIds(Pageable pageable);

    /** 按根分类顺序通过 LATERAL top-K 查找各分类最新可售商品，避免全目录扫描与全局排序。 */
    @Query(value = """
            WITH active_roots AS (
                SELECT r.id, r.position,
                       ARRAY[r.id] || ARRAY(
                           SELECT c.id
                           FROM commerce.product_category c
                           WHERE c.parent_id = r.id AND c.is_active
                       ) AS category_ids
                FROM commerce.product_category r
                WHERE r.parent_id IS NULL AND r.is_active
                ORDER BY r.position, r.id
            ), selected_roots AS (
                SELECT r.id, r.position, top_products.product_ids
                FROM active_roots r
                CROSS JOIN LATERAL (
                    SELECT array_agg(top_p.id ORDER BY top_p.listed_at DESC, top_p.id DESC) AS product_ids
                    FROM (
                        SELECT prod.id, prod.listed_at
                        FROM unnest(r.category_ids) AS cat(category_id)
                        CROSS JOIN LATERAL (
                            SELECT p.id, p.listed_at
                            FROM commerce.product p
                            JOIN commerce.merchant m ON m.id = p.merchant_id AND m.status = 'ACTIVE'
                            WHERE p.status = 'LISTED'
                              AND p.category_id = cat.category_id
                              AND EXISTS (
                                  SELECT 1 FROM commerce.product_sku s
                                  WHERE s.product_id = p.id AND s.is_active
                                    AND (s.stock_quantity IS NULL OR s.stock_quantity > 0)
                              )
                            ORDER BY p.listed_at DESC, p.id DESC
                            LIMIT :productLimit
                        ) prod
                        ORDER BY prod.listed_at DESC, prod.id DESC
                        LIMIT :productLimit
                    ) top_p
                ) top_products
                WHERE top_products.product_ids IS NOT NULL
                ORDER BY r.position, r.id
                LIMIT :categoryLimit
            )
            SELECT r.id AS "categoryId", prod.product_id AS "productId"
            FROM selected_roots r
            CROSS JOIN LATERAL unnest(r.product_ids) WITH ORDINALITY AS prod(product_id, ordinal)
            ORDER BY r.position, r.id, prod.ordinal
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

    /** 卡片列表投影的 SELECT 子句，跳过无界 description 与 videoUrl 等详情列。 */
    String CARD_SELECT = "SELECT p.id AS id, p.merchantId AS merchantId, p.categoryId AS categoryId,"
            + " p.title AS title, p.subtitle AS subtitle, p.coverUrl AS coverUrl, p.listedAt AS listedAt"
            + " FROM ProductEntity p";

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

    /** 仅投影商品主键、标题与封面，供评价列表轻量关联商品摘要。 */
    @Query("SELECT p.id AS id, p.title AS title, p.coverUrl AS coverUrl FROM ProductEntity p WHERE p.id IN :ids")
    List<ProductBriefRow> findBriefsByIdIn(@Param("ids") Collection<Long> ids);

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
