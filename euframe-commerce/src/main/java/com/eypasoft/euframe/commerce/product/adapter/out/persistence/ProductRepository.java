package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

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

    boolean existsByIdAndStatus(Long id, String status);

    /** 按 id 批量取某状态的商品：「我收藏的商品」先拿到一串 id，再一次取回详情。 */
    List<ProductEntity> findByIdInAndStatus(Collection<Long> ids, String status);

    /**
     * 货架只摆营业中的店的商品：店铺被平台暂停或关闭，商品各自的状态不动（恢复营业就原样回来），
     * 但不再出现在货架与联想里。按店铺主键探测，每件商品一次索引查找。
     */
    String ACTIVE_SHOP = " AND EXISTS (SELECT 1 FROM MerchantEntity m WHERE m.id = p.merchantId AND m.status = 'ACTIVE')";

    /**
     * 店面三个排序方法共享的过滤条件。抽成常量拼进各 {@code @Query}，而不是三个方法
     * 各写一遍——各写一遍迟早分叉，出现某一种排序忘了带同一个过滤。
     *
     * <p>keyword 入参已含 {@code %} 通配符（适配器拼好并转义过），这里只负责执行。</p>
     */
    String STOREFRONT_WHERE = " WHERE p.status = :status" + ACTIVE_SHOP
            + " AND (:categoryIds IS NULL OR p.categoryId IN :categoryIds)"
            + " AND (:keyword IS NULL OR LOWER(p.title) LIKE :keyword ESCAPE '\\'"
            + " OR LOWER(p.subtitle) LIKE :keyword ESCAPE '\\')";

    /**
     * 价格排序键：在售规格的最低现金价。纯积分商品（子查询得 NULL）靠 NULLS LAST 沉底——
     * 现金与积分没有汇率，「39.9 元」和「500 积分」不该被排在一起比大小。
     */
    String MIN_CASH_PRICE = "(SELECT MIN(s.priceAmount) FROM ProductSkuEntity s"
            + " WHERE s.productId = p.id AND s.active = true)";

    /** 店面：最近上架的排在前面，对齐 {@code idx_product_storefront}。 */
    @Query("SELECT p FROM ProductEntity p" + STOREFRONT_WHERE + " ORDER BY p.listedAt DESC, p.id DESC")
    Page<ProductEntity> findListedLatest(@Param("status") String status,
                                         @Param("categoryIds") List<Long> categoryIds,
                                         @Param("keyword") String keyword, Pageable pageable);

    /**
     * 店面：按现金起价从低到高。
     *
     * <p>模糊匹配不走索引、价格排序键是逐行子查询：商品是百级量级的运营数据，
     * 全表扫一遍换来查询逻辑一眼可读。量级上去后再考虑物化 min_price 列。</p>
     */
    @Query("SELECT p FROM ProductEntity p" + STOREFRONT_WHERE
            + " ORDER BY " + MIN_CASH_PRICE + " ASC NULLS LAST, p.id")
    Page<ProductEntity> findListedByPriceAsc(@Param("status") String status,
                                             @Param("categoryIds") List<Long> categoryIds,
                                             @Param("keyword") String keyword, Pageable pageable);

    /** 店面：按现金起价从高到低。纯积分商品同样沉底，而不是排在最前。 */
    @Query("SELECT p FROM ProductEntity p" + STOREFRONT_WHERE
            + " ORDER BY " + MIN_CASH_PRICE + " DESC NULLS LAST, p.id")
    Page<ProductEntity> findListedByPriceDesc(@Param("status") String status,
                                              @Param("categoryIds") List<Long> categoryIds,
                                              @Param("keyword") String keyword, Pageable pageable);

    /**
     * 顶栏搜索联想：在售商品的标题。
     *
     * <p>只取 title 一列而不是整个实体：联想面板只显示标题，把商品实体查出来
     * 还要再触发一轮图册/规格装配，为一个输入中途的请求做这些不值当。
     * 只匹配标题不匹配副标题——副标题命中而标题看不出为什么命中，
     * 联想词就成了"莫名其妙冒出来的一行字"。</p>
     */
    @Query("SELECT p.title FROM ProductEntity p"
            + " WHERE p.status = :status" + ACTIVE_SHOP + " AND LOWER(p.title) LIKE :keyword ESCAPE '\\'"
            + " ORDER BY p.listedAt DESC, p.id DESC")
    List<String> suggestListedTitles(@Param("status") String status,
                                     @Param("keyword") String keyword, Pageable pageable);

    /** 只取 (id, title)：后台列评价时标注"评的是哪件"，不为一行文字装配整个聚合。 */
    @Query("SELECT p.id AS id, p.title AS title FROM ProductEntity p WHERE p.id IN :ids")
    List<ProductTitle> findTitlesByIdIn(@Param("ids") Collection<Long> ids);

    /** {@link #findTitlesByIdIn} 的投影。 */
    interface ProductTitle {
        Long getId();

        String getTitle();
    }
}
