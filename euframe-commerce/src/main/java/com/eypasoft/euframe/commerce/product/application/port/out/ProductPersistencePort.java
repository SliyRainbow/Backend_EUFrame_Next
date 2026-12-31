package com.eypasoft.euframe.commerce.product.application.port.out;

import com.eypasoft.euframe.commerce.domain.ProductStatus;
import com.eypasoft.euframe.commerce.product.application.StorefrontFilter;
import com.eypasoft.euframe.commerce.product.application.StorefrontSort;
import com.eypasoft.euframe.commerce.product.domain.Product;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 商品聚合的持久化出站端口。
 *
 * <p>签名里只出现领域类型与 {@code common.model} 的分页抽象：JPA 实体、Spring Data 的
 * Page/Pageable 一旦出现在这里，应用层就又被绑回具体持久化技术（ArchUnit 的
 * applicationPortsMustNotLeakFrameworkAdapters 会拦）。</p>
 *
 * <p>读写的粒度都是整个聚合（商品连同它的全部规格）：规格的增删改必须与商品状态
 * 在同一个事务里成立，拆成两个端口就会出现"商品已上架、规格还没写进去"的中间态。</p>
 */
public interface ProductPersistencePort {

    /** 新建或更新整个聚合，含规格的增删改。返回带已落库 id 的聚合。 */
    Product save(Product product);

    Optional<Product> findById(long productId);

    /**
     * 按规格反查其所属商品（含全部规格）。结算/加购时买家给的是 skuId，
     * 而「在不在售、是什么形态」只有聚合回答得了——不限状态，由应用层判定。
     */
    Optional<Product> findBySkuId(long skuId);

    /** 按规格批量读取购买投影，返回值以 SKU ID 为键。 */
    java.util.Map<Long, PurchaseSku> findPurchaseSkus(java.util.Collection<Long> skuIds);

    /**
     * 商户后台的"我的商品"。
     *
     * @param status 为 null 时返回该商户的全部商品
     */
    PageResult<Product> findByMerchant(long merchantId, ProductStatus status, PageWindow window);

    /** 后台按状态取队列（待审、已驳回、已强制下架等）。 */
    PageResult<Product> findByStatus(ProductStatus status, PageWindow window);

    /** 后台按状态统计商品数量，不装配规格、图册与参数。 */
    long countByStatus(ProductStatus status);

    /** 统计指定商户在某状态下的商品数量，不装配规格、图册与参数。 */
    long countByMerchantAndStatus(long merchantId, ProductStatus status);

    /**
     * 店面浏览：只返回在售商品。
     *
     * @param categoryIds 为 null 或空时不限分类；根分类的展开（带上启用中的子分类）
     *                    在应用层完成，端口只认这一份平铺的 id 列表
     * @param keyword     为 null 时不搜；非 null 时已按标题/副标题的小写模糊匹配拼好通配符
     * @param sort        排序方式；价格排序只按现金起价，纯积分商品沉底
     */
    default PageResult<Product> findListed(List<Long> categoryIds, String keyword, StorefrontSort sort, PageWindow window) {
        return findListed(null, categoryIds, keyword, sort, StorefrontFilter.NONE, window);
    }

    /** merchantId 为空时查询全站目录，否则仅查询指定营业店铺。 */
    default PageResult<Product> findListed(Long merchantId, List<Long> categoryIds, String keyword, StorefrontSort sort, PageWindow window) {
        return findListed(merchantId, categoryIds, keyword, sort, StorefrontFilter.NONE, window);
    }

    /** merchantId 为空时查询全站目录，否则仅查询指定营业店铺；支持货币、价格区间与有货筛选。 */
    PageResult<Product> findListed(Long merchantId, List<Long> categoryIds, String keyword, StorefrontSort sort,
                                   StorefrontFilter filter, PageWindow window);

    /** 店面列表卡片投影：仅加载卡片列与在售规格定价，不查详情正文、图册与参数。 */
    default PageResult<ProductCard> findListedCards(List<Long> categoryIds, String keyword, StorefrontSort sort, PageWindow window) {
        return findListedCards(null, categoryIds, keyword, sort, StorefrontFilter.NONE, window);
    }

    /** merchantId 为空时查询全站卡片目录，否则仅查询指定营业店铺的卡片目录。 */
    default PageResult<ProductCard> findListedCards(Long merchantId, List<Long> categoryIds, String keyword, StorefrontSort sort, PageWindow window) {
        return findListedCards(merchantId, categoryIds, keyword, sort, StorefrontFilter.NONE, window);
    }

    /** merchantId 为空时查询全站卡片目录，否则仅查询指定营业店铺的卡片目录；支持货币、价格区间与有货筛选。 */
    PageResult<ProductCard> findListedCards(Long merchantId, List<Long> categoryIds, String keyword, StorefrontSort sort,
                                            StorefrontFilter filter, PageWindow window);

    /**
     * 顶栏搜索的联想词：在售商品里标题命中关键词的那些，最多 {@code limit} 条。
     *
     * <p>返回的是标题字符串而不是 {@link Product}：联想面板只显示一行文字，
     * 为一个还在输入中的请求装配整个聚合（图册、参数、规格）是白付的代价。</p>
     */
    List<String> suggestListedTitles(String keyword, int limit);

    /**
     * 按 id 批量取在售商品（含规格）。
     *
     * <p>「我收藏的商品」这类先拿到一串 id 再取详情的场景用它——逐个 findById
     * 在一页二十件时就是二十次往返。顺序由调用方负责：这里按 id 返回，
     * 不保证与入参同序。</p>
     */
    List<Product> findListedByIds(Collection<Long> productIds);

    /** 最近上架且至少有一个可购买规格的商品；在数据库内应用数量上限。 */
    List<Product> findAvailableLatest(int limit);

    /** 最近上架且至少有一个可购买规格的商品 ID；供导购合并批量加载卡片。 */
    List<Long> findAvailableLatestIds(int limit);

    /** 按 id 批量取在售商品卡片投影（含在售规格定价，不含图册与参数）；不保证与入参同序。 */
    List<ProductCard> findListedCardsByIds(Collection<Long> productIds);

    /** 按类目顺序选择有可购买商品的顶层分类，每类取最近上架的有限条商品 ID。 */
    List<CategoryPreview> findCategoryPreviews(int categoryLimit, int productsPerCategory);

    record CategoryPreview(long categoryId, List<Long> productIds) {
        public CategoryPreview { productIds = List.copyOf(productIds); }
    }

    /** 在售规格的卡片定价摘要，仅含计算起售价、划线价与售罄状态所需的列。 */
    record ActiveSkuPricing(BigDecimal priceAmount, Long pricePoints, BigDecimal originalAmount, Integer stockQuantity) { }

    /** 店面商品卡片投影，省略详情正文、视频、图册、参数及停用规格。 */
    record ProductCard(
            long id,
            long merchantId,
            Long categoryId,
            String title,
            String subtitle,
            String coverUrl,
            Instant listedAt,
            List<ActiveSkuPricing> activeSkus
    ) {
        public ProductCard {
            activeSkus = activeSkus == null ? List.of() : List.copyOf(activeSkus);
        }
    }

    /**
     * 按 id 批量取商品标题，<strong>不论状态</strong>。
     *
     * <p>商户与平台后台列评价时要显示「评的是哪件」，已下架的商品上的评价也照样要列出来，
     * 所以这里不能复用只认在售商品的 {@link #findListedByIds}。只取标题一列，
     * 不为一行文字装配整个聚合。查不到的 id 不出现在结果里。</p>
     */
    Map<Long, String> findTitles(Collection<Long> productIds);

    /** 按 id 批量取商品标题与封面缩略图（不论状态），供评价列表展示。 */
    default Map<Long, ProductBrief> findBriefs(Collection<Long> productIds) {
        return findTitles(productIds).entrySet().stream()
                .collect(java.util.stream.Collectors.toUnmodifiableMap(
                        Map.Entry::getKey,
                        entry -> new ProductBrief(entry.getValue(), null)
                ));
    }

    record ProductBrief(String title, String coverUrl) { }

    /**
     * 这件商品此刻是否在售。
     *
     * <p>店面上挂在商品下面的东西（评价等）要先确认商品对买家"存在"——非在售商品对买家
     * 等同于不存在。只为这一个布尔去装配整个聚合（规格、图册、参数）是四次查询换一个比特，
     * 所以单独给一个存在性查询。</p>
     */
    boolean isListed(long productId);

    /**
     * 硬删除商品及其规格。
     *
     * <p>订单落地后，订单行必须自带商品名称与成交价的快照，否则删除商品会让历史订单
     * 失去可读性——那时这里不需要改成软删，需要的是订单侧不依赖本表。</p>
     */
    void deleteById(long productId);
}
