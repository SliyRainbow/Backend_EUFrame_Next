package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import com.eypasoft.euframe.commerce.product.domain.ProductMedia;
import com.eypasoft.euframe.commerce.product.application.StorefrontSort;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductPersistencePort;
import com.eypasoft.euframe.commerce.product.domain.Product;
import com.eypasoft.euframe.commerce.product.domain.ProductListing;
import com.eypasoft.euframe.commerce.product.domain.ProductSku;
import com.eypasoft.euframe.commerce.product.domain.SkuPricing;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * 店面列表查询（分类子树过滤 + 关键词 + 排序）在真实 PostgreSQL 上的语义。
 *
 * <p>特意跑真库而不是内存库：本用例要证的几件事——LIKE 转义真的把 % 当字面量、
 * 价格排序的逐行子查询与 NULLS LAST 在 PG 上的行为、count 查询报出的总数——
 * 在 H2 上要么不支持要么行为不同，绿灯会是假的。</p>
 *
 * <p>测试自行建立父子分类，以 {@code it-} 前缀隔离并在结束后清理，不依赖默认业务数据。</p>
 */
class StorefrontQueryIntegrationTest {

    private static final long OWNER_ID = 9951L;
    private long rootCategoryId;
    private static final Instant FIXED_NOW = Instant.parse("2026-09-20T12:00:00Z");

    private EntityManagerFactory entityManagerFactory;
    private ProductPersistencePort storage;
    private long merchantId;
    private long childCategoryId;
    private long otherCategoryId;

    @BeforeEach
    void setUp() {
        DataSource source = PostgresIntegrationDatabase.dataSource();
        LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(source);
        factory.setPackagesToScan(ProductPersistenceUnit.PACKAGES);
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.afterPropertiesSet();
        entityManagerFactory = factory.getObject();

        PlatformTransactionManager transactions = new JpaTransactionManager(entityManagerFactory);
        var sharedEm = SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory);
        JpaRepositoryFactory repositories = new JpaRepositoryFactory(sharedEm);
        storage = new JpaProductStorageAdapter(
                transactional(repositories.getRepository(ProductRepository.class), transactions),
                transactional(repositories.getRepository(ProductSkuRepository.class), transactions),
                transactional(repositories.getRepository(ProductImageRepository.class), transactions),
                transactional(repositories.getRepository(ProductAttributeRepository.class), transactions),
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC), new NamedParameterJdbcTemplate(source));

        executeSql("INSERT INTO identity.user_account (id, password, role, status, created_at,"
                + " updated_at, username, version, token_version)"
                + " VALUES (" + OWNER_ID + ", 'x', 'USER', 1, now(), now(), 'storefront_probe_" + OWNER_ID + "', 0, 1)");
        merchantId = insertMerchant();
        rootCategoryId = insertCategory(null, "it-root", "饰品");
        childCategoryId = insertCategory(rootCategoryId, "it-charm", "挂件");
        otherCategoryId = insertCategory(null, "it-other", "别的货架");
    }

    @AfterEach
    void tearDown() {
        // 顺序即依赖方向：规格引用商品、商品引用商户与分类、子分类引用父分类、商户引用账号。
        executeSql("DELETE FROM commerce.product_sku WHERE product_id IN"
                + " (SELECT id FROM commerce.product WHERE merchant_id = " + merchantId + ")");
        executeSql("DELETE FROM commerce.product WHERE merchant_id = " + merchantId);
        executeSql("DELETE FROM commerce.product_category WHERE slug LIKE 'it-%' AND parent_id IS NOT NULL");
        executeSql("DELETE FROM commerce.product_category WHERE slug LIKE 'it-%'");
        executeSql("DELETE FROM commerce.merchant WHERE owner_user_id = " + OWNER_ID);
        executeSql("DELETE FROM identity.user_account WHERE id = " + OWNER_ID);
        entityManagerFactory.close();
    }

    // ------------------------------------------------------------------
    // 价格排序：只按现金起价，纯积分商品沉底
    // ------------------------------------------------------------------

    @Test
    void priceAscendingOrdersByCheapestCashPriceWithPointsOnlyLast() {
        listed("贵的", null, null, new BigDecimal("39.90"), null);
        listed("便宜的", null, null, new BigDecimal("9.90"), null);
        listed("纯积分的", null, null, null, 500L);

        assertThat(titles(storefrontPage(null, null, StorefrontSort.PRICE_ASC, 0, 20)))
                .containsExactly("便宜的", "贵的", "纯积分的");
    }

    @Test
    void priceDescendingOrdersByCheapestCashPriceWithPointsOnlyLast() {
        listed("贵的", null, null, new BigDecimal("39.90"), null);
        listed("便宜的", null, null, new BigDecimal("9.90"), null);
        listed("纯积分的", null, null, null, 500L);

        // 纯积分商品在降序下同样沉底，而不是被当成「最贵」排在最前
        assertThat(titles(storefrontPage(null, null, StorefrontSort.PRICE_DESC, 0, 20)))
                .containsExactly("贵的", "便宜的", "纯积分的");
    }

    @Test
    void theCheapestActiveSkuSetsTheSortKey() {
        // 多规格商品按最低现金价参与排序：「多规格的」最低 19.90，介于 9.90 与 39.90 之间
        listed("贵的", null, null, new BigDecimal("39.90"), null);
        listed("便宜的", null, null, new BigDecimal("9.90"), null);
        Product multi = Product.draft(merchantId,
                new ProductListing("多规格的", null, null, null, null), ProductMedia.empty());
        multi.addSku(sku("豪华款", new BigDecimal("99.00"), null));
        multi.addSku(sku("标准款", new BigDecimal("19.90"), null));
        multi.submitForListing(false, FIXED_NOW);
        storage.save(multi);

        assertThat(titles(storefrontPage(null, null, StorefrontSort.PRICE_ASC, 0, 20)))
                .containsExactly("便宜的", "多规格的", "贵的");
    }

    // ------------------------------------------------------------------
    // 关键词
    // ------------------------------------------------------------------

    @Test
    void theKeywordHitsTitleAndSubtitleCaseInsensitively() {
        listed("亚克力立牌", null, null, new BigDecimal("39.90"), null);
        listed("徽章", "亚克力材质", null, new BigDecimal("19.90"), null);
        listed("ACRYLIC 挂件", null, null, new BigDecimal("29.90"), null);
        listed("帆布包", null, null, new BigDecimal("59.90"), null);

        // 标题与副标题都参与匹配；查询侧对两边都 LOWER 过，大小写不影响命中
        assertThat(titles(storefrontPage(null, "亚克力", StorefrontSort.LATEST, 0, 20)))
                .containsExactlyInAnyOrder("亚克力立牌", "徽章");
        assertThat(titles(storefrontPage(null, "acrylic", StorefrontSort.LATEST, 0, 20)))
                .containsExactly("ACRYLIC 挂件");
    }

    @Test
    void likeWildcardsInTheKeywordAreTreatedLiterally() {
        listed("满100%回收款", null, null, new BigDecimal("39.90"), null);
        listed("满1000件打折", null, null, new BigDecimal("19.90"), null);
        listed("a_b 限定", null, null, new BigDecimal("9.90"), null);
        listed("axb 普通", null, null, new BigDecimal("9.90"), null);

        // % 与 _ 是 LIKE 通配符：不转义的话「100%」会命中「1000」，「a_b」会命中「axb」
        assertThatCode(() -> storefrontPage(null, "100%", StorefrontSort.LATEST, 0, 20))
                .doesNotThrowAnyException();
        assertThat(titles(storefrontPage(null, "100%", StorefrontSort.LATEST, 0, 20)))
                .containsExactly("满100%回收款");
        assertThat(titles(storefrontPage(null, "a_b", StorefrontSort.LATEST, 0, 20)))
                .containsExactly("a_b 限定");
    }

    // ------------------------------------------------------------------
    // 店铺状态：货架只摆营业中的店的商品
    // ------------------------------------------------------------------

    @Test
    void aSuspendedShopsProductsLeaveTheShelfAndComeBackWithIt() {
        listed("亚克力立牌", null, rootCategoryId, new BigDecimal("39.90"), null);

        executeSql("UPDATE commerce.merchant SET status = 'SUSPENDED' WHERE id = " + merchantId);
        // 商品自己的状态不动，只是不再出现在货架与联想里
        assertThat(titles(storefrontPage(null, null, StorefrontSort.LATEST, 0, 20))).isEmpty();
        assertThat(storage.suggestListedTitles("亚克力", 10)).isEmpty();

        executeSql("UPDATE commerce.merchant SET status = 'ACTIVE' WHERE id = " + merchantId);
        assertThat(titles(storefrontPage(null, null, StorefrontSort.LATEST, 0, 20))).containsExactly("亚克力立牌");
        assertThat(storage.suggestListedTitles("亚克力", 10)).containsExactly("亚克力立牌");
    }

    // ------------------------------------------------------------------
    // 分类过滤（端口收到的是应用层已展开的平铺 id 列表）
    // ------------------------------------------------------------------

    @Test
    void aCategoryIdListMatchesProductsAcrossTheWholeSubtree() {
        listed("直挂根分类的", null, rootCategoryId, new BigDecimal("39.90"), null);
        listed("挂在子分类的", null, childCategoryId, new BigDecimal("19.90"), null);
        listed("别的分类的", null, otherCategoryId, new BigDecimal("9.90"), null);

        // 根分类展开成 [根, 子] 后，两个货架的商品都要在
        assertThat(titles(storefrontPage(List.of(rootCategoryId, childCategoryId), null,
                StorefrontSort.LATEST, 0, 20)))
                .containsExactlyInAnyOrder("直挂根分类的", "挂在子分类的");
        // 子分类精确匹配
        assertThat(titles(storefrontPage(List.of(childCategoryId), null, StorefrontSort.LATEST, 0, 20)))
                .containsExactly("挂在子分类的");
    }

    // ------------------------------------------------------------------
    // 分页
    // ------------------------------------------------------------------

    @Test
    void pagingReportsTheTotalAcrossAllPages() {
        listed("第一件", null, null, new BigDecimal("39.90"), null);
        listed("第二件", null, null, new BigDecimal("29.90"), null);
        listed("第三件", null, null, new BigDecimal("19.90"), null);
        // 草稿不计入总数
        storage.save(Product.draft(merchantId,
                new ProductListing("还没上架的", null, null, null, null), ProductMedia.empty()));

        PageResult<Product> first = storefrontPage(null, null, StorefrontSort.LATEST, 0, 2);
        PageResult<Product> second = storefrontPage(null, null, StorefrontSort.LATEST, 1, 2);

        assertThat(first.totalElements()).isEqualTo(3);
        assertThat(first.content()).hasSize(2);
        assertThat(second.content()).hasSize(1);
        // 两页合起来不重不漏
        assertThat(first.content().stream().map(Product::id).toList())
                .doesNotContainAnyElementsOf(second.content().stream().map(Product::id).toList());
    }

    @Test
    void merchantScopeAppliesToAllSortOrdersSearchAndPageTotals() {
        listed("立牌 A", null, null, new BigDecimal("19.00"), null);
        listed("立牌 B", null, null, new BigDecimal("29.00"), null);
        for (StorefrontSort sort : StorefrontSort.values()) {
            var first = storage.findListed(merchantId, null, "立牌", sort, new PageWindow(0, 1));
            var second = storage.findListed(merchantId, null, "立牌", sort, new PageWindow(1, 1));
            assertThat(first.totalElements()).isEqualTo(2);
            assertThat(second.content()).hasSize(1);
            assertThat(first.content().getFirst().id()).isNotEqualTo(second.content().getFirst().id());
            assertThat(storage.findListed(Long.MAX_VALUE, null, null, sort, new PageWindow(0, 20)).content()).isEmpty();
        }
        executeSql("UPDATE commerce.merchant SET status = 'SUSPENDED' WHERE id = " + merchantId);
        assertThat(storage.findListed(merchantId, null, null, StorefrontSort.LATEST, new PageWindow(0, 20)).content()).isEmpty();
    }

    // ------------------------------------------------------------------

    @Test
    void discoveryFiltersBeforeLimitingAndGroupsChildrenUnderTheirActiveRoot() {
        long direct = listed("根类商品", null, rootCategoryId, BigDecimal.TEN, null);
        long child = listed("子类商品", null, childCategoryId, BigDecimal.TEN, null);
        long other = listed("其他类商品", null, otherCategoryId, BigDecimal.TEN, null);
        long soldOut = listed("售罄", null, rootCategoryId, BigDecimal.TEN, null);
        long disabled = listed("停用规格", null, rootCategoryId, BigDecimal.TEN, null);
        long draft = listed("草稿", null, rootCategoryId, BigDecimal.TEN, null);
        executeSql("UPDATE commerce.product_sku SET stock_quantity=0 WHERE product_id=" + soldOut);
        executeSql("UPDATE commerce.product_sku SET is_active=false WHERE product_id=" + disabled);
        executeSql("UPDATE commerce.product SET status='DRAFT' WHERE id=" + draft);
        assertThat(storage.findAvailableLatest(2)).extracting(Product::id).containsExactly(other, child);
        var previews = storage.findCategoryPreviews(2, 2);
        assertThat(previews).hasSize(2);
        assertThat(previews.getFirst().categoryId()).isEqualTo(rootCategoryId);
        assertThat(previews.getFirst().productIds()).containsExactly(child, direct);
        assertThat(previews.getLast().productIds()).containsExactly(other);
        assertThat(storage.findCategoryPreviews(1, 1)).singleElement().satisfies(preview ->
                assertThat(preview.productIds()).containsExactly(child));
        executeSql("UPDATE commerce.product_category SET is_active=false WHERE id=" + childCategoryId);
        assertThat(storage.findCategoryPreviews(2, 2).getFirst().productIds()).containsExactly(direct);
        executeSql("UPDATE commerce.product_category SET is_active=false WHERE id=" + rootCategoryId);
        assertThat(storage.findCategoryPreviews(2, 2)).singleElement().satisfies(preview ->
                assertThat(preview.categoryId()).isEqualTo(otherCategoryId));
        executeSql("UPDATE commerce.merchant SET status='SUSPENDED' WHERE id=" + merchantId);
        assertThat(storage.findAvailableLatest(3)).isEmpty();
        assertThat(storage.findCategoryPreviews(4, 2)).isEmpty();
    }

    private PageResult<Product> storefrontPage(List<Long> categoryIds, String keyword,
                                               StorefrontSort sort, int page, int size) {
        return storage.findListed(categoryIds, keyword, sort, new PageWindow(page, size));
    }

    private static List<String> titles(PageResult<Product> page) {
        return page.content().stream().map(p -> p.listing().title()).toList();
    }

    /** 落一件单规格的在售商品。cash 为 null 时纯积分计价。 */
    private long listed(String title, String subtitle, Long categoryId, BigDecimal cash, Long points) {
        Product product = Product.draft(merchantId,
                new ProductListing(title, subtitle, null, null, categoryId), ProductMedia.empty());
        product.addSku(ProductSku.create(null, "标准款", new SkuPricing(cash, points, null), 100, 0, null));
        product.submitForListing(false, FIXED_NOW);
        return storage.save(product).id();
    }

    private static ProductSku sku(String name, BigDecimal amount, Long points) {
        return ProductSku.create(null, name, new SkuPricing(amount, points, null), 100, 0, null);
    }

    private long insertMerchant() {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO commerce.merchant (owner_user_id, display_name)"
                    + " VALUES (" + OWNER_ID + ", '店面查询测试商户') RETURNING id");
            try (ResultSet rs = statement.getResultSet()) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException(exception);
        }
    }

    /** 建一个测试分类。slug 以 it- 开头，收尾时按前缀删掉。 */
    private long insertCategory(Long parentId, String slug, String displayName) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO commerce.product_category (parent_id, slug, display_name)"
                    + " VALUES (" + parentId + ", '" + slug + "', '" + displayName + "') RETURNING id");
            try (ResultSet rs = statement.getResultSet()) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException(exception);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T transactional(T repository, PlatformTransactionManager transactions) {
        ProxyFactory proxy = new ProxyFactory(repository);
        proxy.addAdvice(new TransactionInterceptor(transactions, new AnnotationTransactionAttributeSource()));
        return (T) proxy.getProxy();
    }

    private void executeSql(String sql) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (SQLException exception) {
            throw new IllegalStateException(exception.getMessage(), exception);
        }
    }
}
