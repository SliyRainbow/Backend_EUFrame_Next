package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import com.eypasoft.euframe.commerce.product.domain.ProductMedia;
import com.eypasoft.euframe.commerce.product.application.StorefrontCurrency;
import com.eypasoft.euframe.commerce.product.application.StorefrontFilter;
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
import org.hibernate.resource.jdbc.spi.StatementInspector;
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
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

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
    private List<String> executedSql;
    private long merchantId;
    private long childCategoryId;
    private long otherCategoryId;

    @BeforeEach
    void setUp() {
        executedSql = Collections.synchronizedList(new ArrayList<>());
        StatementInspector inspector = sql -> {
            executedSql.add(sql);
            return sql;
        };
        DataSource source = PostgresIntegrationDatabase.dataSource();
        LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(source);
        factory.setPackagesToScan(ProductPersistenceUnit.PACKAGES);
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.setJpaPropertyMap(Map.of("hibernate.session_factory.statement_inspector", inspector));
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
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC),
                new NamedParameterJdbcTemplate(inspectingDataSource(source, inspector)));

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
        // 顺序即依赖方向：评价/收藏/订单引用商品与商户，图册/参数/规格引用商品，商品引用商户与分类，子分类引用父分类，商户引用账号。
        executeSql("DELETE FROM commerce.product_evaluation WHERE product_id IN"
                + " (SELECT id FROM commerce.product WHERE merchant_id = " + merchantId + ")");
        executeSql("DELETE FROM commerce.product_favorite WHERE product_id IN"
                + " (SELECT id FROM commerce.product WHERE merchant_id = " + merchantId + ")");
        executeSql("DELETE FROM commerce.shop_order WHERE merchant_id = " + merchantId);
        executeSql("DELETE FROM commerce.product_image WHERE product_id IN"
                + " (SELECT id FROM commerce.product WHERE merchant_id = " + merchantId + ")");
        executeSql("DELETE FROM commerce.product_attribute WHERE product_id IN"
                + " (SELECT id FROM commerce.product WHERE merchant_id = " + merchantId + ")");
        executeSql("DELETE FROM commerce.product_sku WHERE product_id IN"
                + " (SELECT id FROM commerce.product WHERE merchant_id = " + merchantId + ")");
        executeSql("DELETE FROM commerce.product WHERE merchant_id = " + merchantId);
        executeSql("DELETE FROM commerce.product_category WHERE slug LIKE 'it-%' AND parent_id IS NOT NULL");
        executeSql("DELETE FROM commerce.product_category WHERE slug LIKE 'it-%'");
        executeSql("DELETE FROM commerce.merchant WHERE owner_user_id = " + OWNER_ID);
        executeSql("DELETE FROM identity.user_account WHERE id IN (" + OWNER_ID + ", 9952, 9953, 9954)");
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

        PageResult<ProductPersistencePort.ProductCard> first = storefrontPage(null, null, StorefrontSort.LATEST, 0, 2);
        PageResult<ProductPersistencePort.ProductCard> second = storefrontPage(null, null, StorefrontSort.LATEST, 1, 2);

        assertThat(first.totalElements()).isEqualTo(3);
        assertThat(first.content()).hasSize(2);
        assertThat(second.content()).hasSize(1);
        // 两页合起来不重不漏
        assertThat(first.content().stream().map(ProductPersistencePort.ProductCard::id).toList())
                .doesNotContainAnyElementsOf(second.content().stream().map(ProductPersistencePort.ProductCard::id).toList());
    }

    @Test
    void merchantScopeAppliesToAllSortOrdersSearchAndPageTotals() {
        listed("立牌 A", null, null, new BigDecimal("19.00"), null);
        listed("立牌 B", null, null, new BigDecimal("29.00"), null);
        for (StorefrontSort sort : StorefrontSort.values()) {
            var first = storage.findListedCards(merchantId, null, "立牌", sort, new PageWindow(0, 1));
            var second = storage.findListedCards(merchantId, null, "立牌", sort, new PageWindow(1, 1));
            assertThat(first.totalElements()).isEqualTo(2);
            assertThat(second.content()).hasSize(1);
            assertThat(first.content().getFirst().id()).isNotEqualTo(second.content().getFirst().id());
            assertThat(storage.findListedCards(Long.MAX_VALUE, null, null, sort, new PageWindow(0, 20)).content()).isEmpty();
        }
        executeSql("UPDATE commerce.merchant SET status = 'SUSPENDED' WHERE id = " + merchantId);
        assertThat(storage.findListedCards(merchantId, null, null, StorefrontSort.LATEST, new PageWindow(0, 20)).content()).isEmpty();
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
        assertThat(storage.findAvailableLatestIds(2)).containsExactly(other, child);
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
        assertThat(storage.findAvailableLatestIds(3)).isEmpty();
        assertThat(storage.findCategoryPreviews(4, 2)).isEmpty();
    }

    @Test
    void categoryPreviewsOrderRootsSkipEmptyAttributeChildrenAndRespectLimits() {
        long emptyEarlyRoot = insertCategory(null, "it-preview-empty", "空分类", 10);
        long childOnlyRoot = insertCategory(null, "it-preview-child-only", "仅子分类有货", 20);
        long activeChildA = insertCategory(childOnlyRoot, "it-preview-child-a", "启用子类A", 0);
        long activeChildB = insertCategory(childOnlyRoot, "it-preview-child-b", "启用子类B", 1);
        long inactiveChild = insertCategory(childOnlyRoot, "it-preview-child-off", "停用子类", 2);
        executeSql("UPDATE commerce.product_category SET is_active = false WHERE id = " + inactiveChild);

        // 与 childOnlyRoot 相同 position=20，但 id 更大，应排在 childOnlyRoot 之后
        long samePosLaterRoot = insertCategory(null, "it-preview-same-pos", "同位较后根类", 20);
        long unavailableOnlyRoot = insertCategory(null, "it-preview-unavail", "全不可售根类", 25);
        long fourthRoot = insertCategory(null, "it-preview-fourth", "第四根类", 30);

        // emptyEarlyRoot 无商品；childOnlyRoot 仅在启用子分类有可售商品（含同时间按 id 倒序决胜与不限量库存）
        long childOld = listedAt("子类旧品", null, activeChildA, BigDecimal.TEN, null, FIXED_NOW.minusSeconds(300));
        long childTieFirst = listedAt("子类同刻先", null, activeChildA, BigDecimal.TEN, null, FIXED_NOW.minusSeconds(100));
        long childTieSecond = listedAt("子类同刻后", null, activeChildB, BigDecimal.TEN, null, FIXED_NOW.minusSeconds(100));
        executeSql("UPDATE commerce.product_sku SET stock_quantity = NULL WHERE product_id = " + childTieSecond);
        listedAt("停用子类商品", null, inactiveChild, BigDecimal.TEN, null, FIXED_NOW);

        long samePosOld = listedAt("同位旧品", null, samePosLaterRoot, BigDecimal.TEN, null, FIXED_NOW.minusSeconds(200));
        long samePosNew = listedAt("同位新品", null, samePosLaterRoot, BigDecimal.TEN, null, FIXED_NOW.minusSeconds(50));
        long samePosNewest = listedAt("同位最新", null, samePosLaterRoot, BigDecimal.TEN, null, FIXED_NOW.minusSeconds(10));

        // unavailableOnlyRoot 仅有售罄、停用规格、非在售、以及暂停商户的商品，应被跳过且不占 categoryLimit
        long soldOut = listedAt("不可售-售罄", null, unavailableOnlyRoot, BigDecimal.TEN, null, FIXED_NOW);
        executeSql("UPDATE commerce.product_sku SET stock_quantity = 0 WHERE product_id = " + soldOut);
        long inactiveSku = listedAt("不可售-停用规格", null, unavailableOnlyRoot, BigDecimal.TEN, null, FIXED_NOW);
        executeSql("UPDATE commerce.product_sku SET is_active = false WHERE product_id = " + inactiveSku);
        long delisted = listedAt("不可售-已下架", null, unavailableOnlyRoot, BigDecimal.TEN, null, FIXED_NOW);
        executeSql("UPDATE commerce.product SET status = 'DELISTED' WHERE id = " + delisted);

        insertProbeUser(9952L);
        long suspendedMerchantId = insertMerchant(9952L, "SUSPENDED");
        try {
            Product suspendedProduct = Product.draft(suspendedMerchantId,
                    new ProductListing("暂停店铺商品", null, null, null, unavailableOnlyRoot), ProductMedia.empty());
            suspendedProduct.addSku(sku("标准款", BigDecimal.TEN, null));
            suspendedProduct.submitForListing(false, FIXED_NOW);
            storage.save(suspendedProduct);

            long fourthProduct = listedAt("第四根类商品", null, fourthRoot, BigDecimal.TEN, null, FIXED_NOW.minusSeconds(60));

            executedSql.clear();
            var previews = storage.findCategoryPreviews(3, 2);
            List<String> previewSql = List.copyOf(executedSql);

            assertThat(previews).hasSize(3);
            assertThat(previews.stream().map(ProductPersistencePort.CategoryPreview::categoryId).toList())
                    .containsExactly(childOnlyRoot, samePosLaterRoot, fourthRoot)
                    .doesNotContain(emptyEarlyRoot, unavailableOnlyRoot);
            assertThat(previews.get(0).productIds()).containsExactly(childTieSecond, childTieFirst)
                    .doesNotContain(childOld);
            assertThat(previews.get(1).productIds()).containsExactly(samePosNewest, samePosNew)
                    .doesNotContain(samePosOld);
            assertThat(previews.get(2).productIds()).containsExactly(fourthProduct);

            assertThat(previewSql).hasSize(1);
            assertThat(previewSql.getFirst().toLowerCase(Locale.ROOT))
                    .contains("lateral")
                    .doesNotContain("row_number(");

            // 严格验证 categoryLimit=2, productLimit=1 截断
            var capped = storage.findCategoryPreviews(2, 1);
            assertThat(capped).hasSize(2);
            assertThat(capped.get(0).categoryId()).isEqualTo(childOnlyRoot);
            assertThat(capped.get(0).productIds()).containsExactly(childTieSecond);
            assertThat(capped.get(1).categoryId()).isEqualTo(samePosLaterRoot);
            assertThat(capped.get(1).productIds()).containsExactly(samePosNewest);
        } finally {
            executeSql("DELETE FROM commerce.product_sku WHERE product_id IN"
                    + " (SELECT id FROM commerce.product WHERE merchant_id = " + suspendedMerchantId + ")");
            executeSql("DELETE FROM commerce.product WHERE merchant_id = " + suspendedMerchantId);
            executeSql("DELETE FROM commerce.merchant WHERE id = " + suspendedMerchantId);
        }
    }

    @Test
    void cardProjectionsSkipImagesAttributesAndDescriptionOnSixtyProductPage() {
        String longDescription = "超长商品详情说明".repeat(500);
        List<Long> insertedIds = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            long cat = i % 3 == 0 ? rootCategoryId : (i % 3 == 1 ? childCategoryId : otherCategoryId);
            Product product = Product.draft(merchantId,
                    new ProductListing("卡片商品-" + i, "副标题-" + i, longDescription,
                            "https://cdn.example.com/cover-" + i + ".png", cat),
                    new ProductMedia("https://cdn.example.com/video-" + i + ".mp4",
                            List.of("https://cdn.example.com/img1-" + i + ".png",
                                    "https://cdn.example.com/img2-" + i + ".png"),
                            List.of(new ProductMedia.ProductAttribute("材质", "亚克力"),
                                    new ProductMedia.ProductAttribute("尺寸", "15cm"))));
            product.addSku(ProductSku.create(null, "在售款",
                    new SkuPricing(new BigDecimal(10 + i).setScale(2), null, new BigDecimal(20 + i).setScale(2)),
                    10, 0, null));
            ProductSku disabled = ProductSku.create(null, "停用款",
                    new SkuPricing(new BigDecimal("1.00"), null, null), 10, 1, null);
            product.addSku(disabled);
            product.submitForListing(false, FIXED_NOW.plusSeconds(i));
            Product saved = storage.save(product);
            insertedIds.add(saved.id());
            executeSql("UPDATE commerce.product_sku SET is_active = false WHERE product_id = " + saved.id()
                    + " AND display_name = '停用款'");
        }

        // 1. 验证轻量卡片分页的 SQL 次数、投影列与最新上架排序
        executedSql.clear();
        long cardStart = System.nanoTime();
        PageResult<ProductPersistencePort.ProductCard> cardPage =
                storage.findListedCards(merchantId, null, null, StorefrontSort.LATEST, new PageWindow(0, 60));
        long cardDurationMs = (System.nanoTime() - cardStart) / 1_000_000L;
        List<String> cardSql = List.copyOf(executedSql);

        System.out.printf(Locale.ROOT,
                "Storefront 60-product listing: cards=%d queries (%d ms)%n",
                cardSql.size(), cardDurationMs);

        List<Long> expectedLatestIds = insertedIds.reversed();
        assertThat(cardPage.totalElements()).isEqualTo(60);
        assertThat(cardPage.content()).hasSize(60);
        assertThat(cardPage.content().stream().map(ProductPersistencePort.ProductCard::id).toList())
                .isEqualTo(expectedLatestIds);
        assertThat(cardPage.content()).allSatisfy(card -> assertThat(card.activeSkus()).hasSize(1));
        assertThat(cardSql.size()).isLessThanOrEqualTo(3);
        assertThat(cardSql).noneMatch(sql -> sql.toLowerCase(Locale.ROOT).contains("product_image"));
        assertThat(cardSql).noneMatch(sql -> sql.toLowerCase(Locale.ROOT).contains("product_attribute"));
        assertThat(cardSql).noneMatch(sql -> sql.toLowerCase(Locale.ROOT).contains("description"));
        assertThat(cardSql).noneMatch(sql -> sql.toLowerCase(Locale.ROOT).contains("video_url"));

        // 2. 验证价格升序与降序仅按在售规格现金价排序（停用款 1.00 不参与）
        var priceAscIds = storage.findListedCards(merchantId, null, null, StorefrontSort.PRICE_ASC, new PageWindow(0, 20))
                .content().stream().map(ProductPersistencePort.ProductCard::id).toList();
        assertThat(priceAscIds).isEqualTo(insertedIds.subList(0, 20));
        var priceDescIds = storage.findListedCards(merchantId, null, null, StorefrontSort.PRICE_DESC, new PageWindow(0, 20))
                .content().stream().map(ProductPersistencePort.ProductCard::id).toList();
        assertThat(priceDescIds).isEqualTo(expectedLatestIds.subList(0, 20));

        // 3. 验证导购合并加载（findAvailableLatestIds + findCategoryPreviews + findListedCardsByIds）
        executedSql.clear();
        var arrivalIds = storage.findAvailableLatestIds(3);
        var previews = storage.findCategoryPreviews(4, 2);
        var mergedIds = Stream.concat(arrivalIds.stream(), previews.stream().flatMap(p -> p.productIds().stream()))
                .distinct().toList();
        var discoveryCards = storage.findListedCardsByIds(mergedIds);
        List<String> discoverySql = List.copyOf(executedSql);

        System.out.printf(Locale.ROOT,
                "Storefront discovery: merged-cards=%d queries%n",
                discoverySql.size());

        assertThat(arrivalIds).isEqualTo(expectedLatestIds.subList(0, 3));
        assertThat(discoveryCards).hasSize(mergedIds.size());
        assertThat(discoverySql.size()).isLessThanOrEqualTo(4);
        assertThat(discoverySql).noneMatch(sql -> sql.toLowerCase(Locale.ROOT).contains("product_image"));
        assertThat(discoverySql).noneMatch(sql -> sql.toLowerCase(Locale.ROOT).contains("product_attribute"));
        assertThat(discoverySql).noneMatch(sql -> sql.toLowerCase(Locale.ROOT).contains("description"));
        assertThat(discoverySql).noneMatch(sql -> sql.toLowerCase(Locale.ROOT).contains("video_url"));
    }

    // ------------------------------------------------------------------
    // 货币、价格区间、有货筛选与积分排序（真库语义）
    // ------------------------------------------------------------------

    @Test
    void currencyTypeFiltersCashAndPointsIndependently() {
        listed("纯现金", null, null, new BigDecimal("25.00"), null);
        listed("纯积分", null, null, null, 300L);
        listed("双货币", null, null, new BigDecimal("49.00"), 600L);

        StorefrontFilter cashOnly = new StorefrontFilter(StorefrontCurrency.CASH, null, null, false);
        StorefrontFilter pointsOnly = new StorefrontFilter(StorefrontCurrency.POINTS, null, null, false);

        assertThat(cardTitles(storage.findListedCards(merchantId, null, null, StorefrontSort.LATEST, cashOnly, new PageWindow(0, 20))))
                .containsExactlyInAnyOrder("纯现金", "双货币");

        assertThat(cardTitles(storage.findListedCards(merchantId, null, null, StorefrontSort.LATEST, pointsOnly, new PageWindow(0, 20))))
                .containsExactlyInAnyOrder("纯积分", "双货币");
    }

    @Test
    void priceBoundsApplyToCashWhenOmittedOrCashAndToPointsWhenPoints() {
        listed("现金10", null, null, new BigDecimal("10.00"), null);
        listed("现金50", null, null, new BigDecimal("50.00"), null);
        listed("现金120", null, null, new BigDecimal("120.00"), null);
        listed("积分50", null, null, null, 50L);
        listed("积分500", null, null, null, 500L);
        listed("积分800", null, null, null, 800L);

        // 未传 currencyType 时，价格区间按现金价比较，绝不混入积分值恰好在区间内的纯积分商品
        StorefrontFilter omittedCurrencyRange = new StorefrontFilter(null, new BigDecimal("20"), new BigDecimal("100"), false);
        assertThat(cardTitles(storage.findListedCards(merchantId, null, null, StorefrontSort.LATEST, omittedCurrencyRange, new PageWindow(0, 20))))
                .containsExactly("现金50");

        StorefrontFilter cashRange = new StorefrontFilter(StorefrontCurrency.CASH, new BigDecimal("20"), new BigDecimal("100"), false);
        assertThat(cardTitles(storage.findListedCards(merchantId, null, null, StorefrontSort.LATEST, cashRange, new PageWindow(0, 20))))
                .containsExactly("现金50");

        // currencyType=POINTS 时，价格区间按积分价比较（含小数边界向上/向下取整语义）
        StorefrontFilter pointsRange = new StorefrontFilter(StorefrontCurrency.POINTS, new BigDecimal("50.5"), new BigDecimal("500.9"), false);
        assertThat(cardTitles(storage.findListedCards(merchantId, null, null, StorefrontSort.LATEST, pointsRange, new PageWindow(0, 20))))
                .containsExactly("积分500");
    }

    @Test
    void inStockOnlyRequiresActiveInStockSkuAndCombinesWithCurrencyAndPriceOnSameSku() {
        listed("正常有货", null, null, new BigDecimal("40.00"), null);
        long unlimited = listed("不限量积分", null, null, null, 300L);
        executeSql("UPDATE commerce.product_sku SET stock_quantity = NULL WHERE product_id = " + unlimited);
        long soldOut = listed("已售罄", null, null, new BigDecimal("40.00"), null);
        executeSql("UPDATE commerce.product_sku SET stock_quantity = 0 WHERE product_id = " + soldOut);

        // 多规格商品：SKU1 价格命中但售罄，SKU2 有货但超出价格区间 -> 组合筛选不应误命中
        Product split = Product.draft(merchantId,
                new ProductListing("拆开满足的多规格", null, null, null, null), ProductMedia.empty());
        split.addSku(ProductSku.create(null, "低价售罄", new SkuPricing(new BigDecimal("40.00"), null, null), 10, 0, null));
        split.addSku(ProductSku.create(null, "高价有货", new SkuPricing(new BigDecimal("200.00"), null, null), 10, 1, null));
        split.submitForListing(false, FIXED_NOW);
        long splitId = storage.save(split).id();
        executeSql("UPDATE commerce.product_sku SET stock_quantity = 0 WHERE product_id = " + splitId
                + " AND display_name = '低价售罄'");

        // 停用规格即使有货且命中价格也不应让商品命中
        Product disabledMatch = Product.draft(merchantId,
                new ProductListing("停用低价规格", null, null, null, null), ProductMedia.empty());
        disabledMatch.addSku(ProductSku.create(null, "停用低价", new SkuPricing(new BigDecimal("40.00"), null, null), 10, 0, null));
        disabledMatch.addSku(ProductSku.create(null, "在售高价", new SkuPricing(new BigDecimal("200.00"), null, null), 10, 1, null));
        disabledMatch.submitForListing(false, FIXED_NOW);
        long disabledId = storage.save(disabledMatch).id();
        executeSql("UPDATE commerce.product_sku SET is_active = false WHERE product_id = " + disabledId
                + " AND display_name = '停用低价'");

        StorefrontFilter inStockAny = new StorefrontFilter(null, null, null, true);
        assertThat(cardTitles(storage.findListedCards(merchantId, null, null, StorefrontSort.LATEST, inStockAny, new PageWindow(0, 20))))
                .containsExactlyInAnyOrder("正常有货", "不限量积分", "拆开满足的多规格", "停用低价规格");

        StorefrontFilter combinedCash = new StorefrontFilter(StorefrontCurrency.CASH, new BigDecimal("20"), new BigDecimal("100"), true);
        var cashCards = storage.findListedCards(merchantId, null, null, StorefrontSort.LATEST, combinedCash, new PageWindow(0, 20));
        assertThat(cardTitles(cashCards)).containsExactly("正常有货");
        assertThat(cashCards.totalElements()).isEqualTo(1);

        StorefrontFilter combinedPoints = new StorefrontFilter(StorefrontCurrency.POINTS, null, new BigDecimal("500"), true);
        var pointsCards = storage.findListedCards(merchantId, null, null, StorefrontSort.LATEST, combinedPoints, new PageWindow(0, 20));
        assertThat(cardTitles(pointsCards)).containsExactly("不限量积分");
        assertThat(pointsCards.totalElements()).isEqualTo(1);
    }

    @Test
    void pointsCurrencySortsPriceAscAndDescByMinActivePointsPrice() {
        listed("纯现金", null, null, new BigDecimal("5.00"), null);
        listed("积分500", null, null, null, 500L);
        listed("积分100", null, null, null, 100L);
        Product multiPoints = Product.draft(merchantId,
                new ProductListing("积分多规格250", null, null, null, null), ProductMedia.empty());
        multiPoints.addSku(sku("高配", null, 900L));
        multiPoints.addSku(sku("标配", null, 250L));
        multiPoints.submitForListing(false, FIXED_NOW);
        storage.save(multiPoints);

        StorefrontFilter pointsOnly = new StorefrontFilter(StorefrontCurrency.POINTS, null, null, false);
        assertThat(cardTitles(storage.findListedCards(merchantId, null, null, StorefrontSort.PRICE_ASC, pointsOnly, new PageWindow(0, 20))))
                .containsExactly("积分100", "积分多规格250", "积分500");
        assertThat(cardTitles(storage.findListedCards(merchantId, null, null, StorefrontSort.PRICE_DESC, pointsOnly, new PageWindow(0, 20))))
                .containsExactly("积分500", "积分多规格250", "积分100");
    }

    @Test
    void salesDescOrdersByPaidAndFulfilledQuantityWithFavoritesAndNewestTieBreakers() {
        insertProbeUser(9952L);
        insertProbeUser(9953L);

        long topSeller = listedAt("销量最高", null, rootCategoryId, new BigDecimal("49.00"), null, FIXED_NOW.minusSeconds(400));
        long tiedMoreFav = listedAt("同销量多收藏", null, rootCategoryId, new BigDecimal("49.00"), null, FIXED_NOW.minusSeconds(300));
        long tiedLessFavNewer = listedAt("同销量少收藏新", null, rootCategoryId, new BigDecimal("49.00"), null, FIXED_NOW.minusSeconds(100));
        long tiedLessFavOlder = listedAt("同销量少收藏旧", null, rootCategoryId, new BigDecimal("49.00"), null, FIXED_NOW.minusSeconds(200));
        long unpaidOrRefunded = listedAt("未付款或已退款", null, rootCategoryId, new BigDecimal("49.00"), null, FIXED_NOW);
        long soldOutPoints = listedAt("积分售罄高销量", null, otherCategoryId, null, 300L, FIXED_NOW.minusSeconds(50));
        executeSql("UPDATE commerce.product_sku SET stock_quantity = 0 WHERE product_id = " + soldOutPoints);

        // PAID + SHIPPED + FULFILLED 累计销量：topSeller = 2 + 3 + 4 = 9
        insertOrderLine("IT-S-1", "PAID", topSeller, 2);
        insertOrderLine("IT-S-2", "SHIPPED", topSeller, 3);
        insertOrderLine("IT-S-3", "FULFILLED", topSeller, 4);

        // 三件同为销量 5，按收藏数（2 vs 1 vs 1）再按最新上架时间决胜
        insertOrderLine("IT-S-4", "FULFILLED", tiedMoreFav, 5);
        insertOrderLine("IT-S-5", "PAID", tiedLessFavNewer, 5);
        insertOrderLine("IT-S-6", "SHIPPED", tiedLessFavOlder, 5);
        insertFavorite(OWNER_ID, tiedMoreFav);
        insertFavorite(9952L, tiedMoreFav);
        insertFavorite(OWNER_ID, tiedLessFavNewer);
        insertFavorite(OWNER_ID, tiedLessFavOlder);

        // PENDING_PAYMENT / CANCELLED / REFUNDED 不计入销量
        insertOrderLine("IT-S-7", "PENDING_PAYMENT", unpaidOrRefunded, 50);
        insertOrderLine("IT-S-8", "CANCELLED", unpaidOrRefunded, 50);
        insertOrderLine("IT-S-9", "REFUNDED", unpaidOrRefunded, 50);

        // 另一分类且售罄的积分商品，销量最高（20），用来验证与筛选条件组合
        insertOrderLine("IT-S-10", "FULFILLED", soldOutPoints, 20);

        List<String> expectedAll = List.of(
                "积分售罄高销量", "销量最高", "同销量多收藏", "同销量少收藏新", "同销量少收藏旧", "未付款或已退款");
        assertThat(cardTitles(storage.findListedCards(merchantId, null, null, StorefrontSort.SALES_DESC, StorefrontFilter.NONE, new PageWindow(0, 20))))
                .containsExactlyElementsOf(expectedAll);

        // 分页不重不漏
        var page0 = storage.findListedCards(merchantId, null, null, StorefrontSort.SALES_DESC, StorefrontFilter.NONE, new PageWindow(0, 2));
        var page1 = storage.findListedCards(merchantId, null, null, StorefrontSort.SALES_DESC, StorefrontFilter.NONE, new PageWindow(1, 2));
        assertThat(page0.totalElements()).isEqualTo(6);
        assertThat(cardTitles(page0)).containsExactly("积分售罄高销量", "销量最高");
        assertThat(cardTitles(page1)).containsExactly("同销量多收藏", "同销量少收藏新");

        // 组合筛选：CASH + 价格区间 + 有货 + 分类
        StorefrontFilter cashInStock = new StorefrontFilter(StorefrontCurrency.CASH, new BigDecimal("20"), new BigDecimal("100"), true);
        assertThat(cardTitles(storage.findListedCards(
                merchantId, List.of(rootCategoryId), null, StorefrontSort.SALES_DESC, cashInStock, new PageWindow(0, 20))))
                .containsExactly("销量最高", "同销量多收藏", "同销量少收藏新", "同销量少收藏旧", "未付款或已退款");
    }

    @Test
    void ratingDescOrdersByVisibleAverageScoreWithReviewCountAndNewestTieBreakers() {
        insertProbeUser(9952L);
        insertProbeUser(9953L);
        insertProbeUser(9954L);

        long fiveStarTwoReviews = listedAt("五星双评", null, rootCategoryId, new BigDecimal("30.00"), null, FIXED_NOW.minusSeconds(500));
        long fiveStarOneReviewNew = listedAt("五星单评新", null, rootCategoryId, new BigDecimal("30.00"), null, FIXED_NOW.minusSeconds(100));
        long fiveStarOneReviewOld = listedAt("五星单评旧", null, rootCategoryId, new BigDecimal("30.00"), null, FIXED_NOW.minusSeconds(200));
        long fourPointFive = listedAt("四点五星", null, rootCategoryId, new BigDecimal("30.00"), null, FIXED_NOW.minusSeconds(300));
        long onlyHiddenReview = listedAt("仅被屏蔽评价", null, rootCategoryId, new BigDecimal("30.00"), null, FIXED_NOW);
        long unratedOlder = listedAt("无评价较旧", null, rootCategoryId, new BigDecimal("30.00"), null, FIXED_NOW.minusSeconds(50));

        insertEvaluation(fiveStarTwoReviews, OWNER_ID, 5, false);
        insertEvaluation(fiveStarTwoReviews, 9952L, 5, false);
        // 屏蔽掉一条 1 星差评：公开均分仍应是 5.0
        insertEvaluation(fiveStarTwoReviews, 9953L, 1, true);

        insertEvaluation(fiveStarOneReviewNew, OWNER_ID, 5, false);
        insertEvaluation(fiveStarOneReviewOld, OWNER_ID, 5, false);

        insertEvaluation(fourPointFive, OWNER_ID, 5, false);
        insertEvaluation(fourPointFive, 9952L, 4, false);

        // 唯一评价被屏蔽，应视作无评价沉底（并按最新上架时间排在 unratedOlder 前面）
        insertEvaluation(onlyHiddenReview, 9954L, 5, true);

        List<String> expected = List.of(
                "五星双评", "五星单评新", "五星单评旧", "四点五星", "仅被屏蔽评价", "无评价较旧");
        assertThat(cardTitles(storage.findListedCards(merchantId, null, null, StorefrontSort.RATING_DESC, StorefrontFilter.NONE, new PageWindow(0, 20))))
                .containsExactlyElementsOf(expected);

        // 与筛选条件组合（现金范围 + 有货）
        StorefrontFilter cashFilter = new StorefrontFilter(StorefrontCurrency.CASH, new BigDecimal("10"), new BigDecimal("50"), true);
        assertThat(cardTitles(storage.findListedCards(merchantId, null, null, StorefrontSort.RATING_DESC, cashFilter, new PageWindow(0, 3))))
                .containsExactly("五星双评", "五星单评新", "五星单评旧");
    }

    @Test
    void orderStatusTransitionsRefundsNullProductLineAndFavoritesSyncMetrics() {
        insertProbeUser(9952L);

        long productA = listedAt("商品A", null, rootCategoryId, new BigDecimal("30.00"), null, FIXED_NOW.minusSeconds(200));
        long productB = listedAt("商品B", null, rootCategoryId, new BigDecimal("30.00"), null, FIXED_NOW.minusSeconds(100));

        // 1. PENDING_PAYMENT 订单（含两件商品及一条 product_id IS NULL 的历史快照行）不计入销量
        long order1 = insertOrder("IT-T-1", "PENDING_PAYMENT");
        insertOrderLineRow(order1, productA, 4);
        insertOrderLineRow(order1, productB, 2);
        insertOrderLineRow(order1, null, 10);

        assertThat(querySoldQty(productA)).isEqualTo(0L);
        assertThat(querySoldQty(productB)).isEqualTo(0L);

        // 2. PENDING_PAYMENT -> PAID：同事务按 product_id 升序累加销量
        executeSql("UPDATE commerce.shop_order SET status = 'PAID', payment_method = 'BALANCE', paid_at = now()"
                + " WHERE id = " + order1);
        assertThat(querySoldQty(productA)).isEqualTo(4L);
        assertThat(querySoldQty(productB)).isEqualTo(2L);
        assertThat(cardTitles(storage.findListedCards(merchantId, null, null, StorefrontSort.SALES_DESC,
                StorefrontFilter.NONE, new PageWindow(0, 20))))
                .containsExactly("商品A", "商品B");

        // 3. PAID -> SHIPPED -> FULFILLED：仍在计入集合内，不重复累加
        executeSql("UPDATE commerce.shop_order SET status = 'SHIPPED' WHERE id = " + order1);
        executeSql("UPDATE commerce.shop_order SET status = 'FULFILLED' WHERE id = " + order1);
        assertThat(querySoldQty(productA)).isEqualTo(4L);
        assertThat(querySoldQty(productB)).isEqualTo(2L);

        // 4. FULFILLED -> REFUNDED：离开计入集合，销量扣减归零
        executeSql("UPDATE commerce.shop_order SET status = 'REFUNDED' WHERE id = " + order1);
        assertThat(querySoldQty(productA)).isEqualTo(0L);
        assertThat(querySoldQty(productB)).isEqualTo(0L);

        // 5. PAID -> CANCELLED：同样扣减销量
        long order2 = insertOrder("IT-T-2", "PAID");
        insertOrderLineRow(order2, productA, 3);
        assertThat(querySoldQty(productA)).isEqualTo(3L);
        executeSql("UPDATE commerce.shop_order SET status = 'CANCELLED', paid_at = NULL, payment_method = NULL,"
                + " cancelled_at = now(), cancel_reason = 'buyer cancelled' WHERE id = " + order2);
        assertThat(querySoldQty(productA)).isEqualTo(0L);

        // 6. 收藏增删同步更新 favorite_count 并影响同销量决胜顺序
        insertFavorite(OWNER_ID, productA);
        insertFavorite(9952L, productA);
        insertFavorite(OWNER_ID, productB);
        assertThat(cardTitles(storage.findListedCards(merchantId, null, null, StorefrontSort.SALES_DESC,
                StorefrontFilter.NONE, new PageWindow(0, 20))))
                .containsExactly("商品A", "商品B");

        executeSql("DELETE FROM commerce.product_favorite WHERE product_id = " + productA);
        assertThat(cardTitles(storage.findListedCards(merchantId, null, null, StorefrontSort.SALES_DESC,
                StorefrontFilter.NONE, new PageWindow(0, 20))))
                .containsExactly("商品B", "商品A");
    }

    @Test
    void evaluationHideUnhideAndDeleteSyncVisibleRatingMetrics() {
        insertProbeUser(9952L);

        long productA = listedAt("评价商品A", null, rootCategoryId, new BigDecimal("30.00"), null, FIXED_NOW.minusSeconds(200));
        long productB = listedAt("评价商品B", null, rootCategoryId, new BigDecimal("30.00"), null, FIXED_NOW.minusSeconds(100));

        insertEvaluation(productA, OWNER_ID, 5, false);
        insertEvaluation(productB, OWNER_ID, 4, false);

        assertThat(cardTitles(storage.findListedCards(merchantId, null, null, StorefrontSort.RATING_DESC,
                StorefrontFilter.NONE, new PageWindow(0, 20))))
                .containsExactly("评价商品A", "评价商品B");

        // 屏蔽商品A的唯一评价：visible_review_count 归零、avg_score 变 NULL，商品A沉底
        executeSql("UPDATE commerce.product_evaluation SET hidden_at = now(), hidden_reason = 'moderated'"
                + " WHERE product_id = " + productA);
        assertThat(queryAvgScore(productA)).isNull();
        assertThat(cardTitles(storage.findListedCards(merchantId, null, null, StorefrontSort.RATING_DESC,
                StorefrontFilter.NONE, new PageWindow(0, 20))))
                .containsExactly("评价商品B", "评价商品A");

        // 解除屏蔽：avg_score 与排名立即恢复
        executeSql("UPDATE commerce.product_evaluation SET hidden_at = NULL, hidden_reason = NULL"
                + " WHERE product_id = " + productA);
        assertThat(queryAvgScore(productA)).isEqualByComparingTo("5");
        assertThat(cardTitles(storage.findListedCards(merchantId, null, null, StorefrontSort.RATING_DESC,
                StorefrontFilter.NONE, new PageWindow(0, 20))))
                .containsExactly("评价商品A", "评价商品B");

        // 删除商品A的评价：avg_score 再次变 NULL，商品A沉底
        executeSql("DELETE FROM commerce.product_evaluation WHERE product_id = " + productA);
        assertThat(queryAvgScore(productA)).isNull();
        assertThat(cardTitles(storage.findListedCards(merchantId, null, null, StorefrontSort.RATING_DESC,
                StorefrontFilter.NONE, new PageWindow(0, 20))))
                .containsExactly("评价商品B", "评价商品A");
    }

    @Test
    void metricSortsUseEarlyStopPaginationWithoutWindowCountOrLateral() {
        long p1 = listedAt("指标商品1", "副标题一", rootCategoryId, new BigDecimal("20.00"), null, FIXED_NOW.minusSeconds(400));
        long p2 = listedAt("指标商品2", "副标题二", rootCategoryId, new BigDecimal("30.00"), null, FIXED_NOW.minusSeconds(300));
        long p3 = listedAt("指标商品3", "副标题三", rootCategoryId, new BigDecimal("40.00"), null, FIXED_NOW.minusSeconds(200));
        long p4PointsOnly = listedAt("指标商品4-纯积分", "副标题四", rootCategoryId, null, 500L, FIXED_NOW.minusSeconds(100));
        insertOrderLine("IT-Q-1", "PAID", p1, 5);
        insertFavorite(OWNER_ID, p2);
        insertEvaluation(p3, OWNER_ID, 5, false);
        insertEvaluation(p2, OWNER_ID, 4, false);
        insertEvaluation(p1, OWNER_ID, 3, false);

        Map<StorefrontSort, List<Long>> expectedOrder = Map.of(
                StorefrontSort.PRICE_ASC, List.of(p1, p2, p3, p4PointsOnly),
                StorefrontSort.PRICE_DESC, List.of(p3, p2, p1, p4PointsOnly),
                StorefrontSort.SALES_DESC, List.of(p1, p2, p4PointsOnly, p3),
                StorefrontSort.RATING_DESC, List.of(p3, p2, p1, p4PointsOnly));

        for (StorefrontSort sort : List.of(
                StorefrontSort.PRICE_ASC, StorefrontSort.PRICE_DESC,
                StorefrontSort.SALES_DESC, StorefrontSort.RATING_DESC)) {
            List<Long> expectedIds = expectedOrder.get(sort);

            // 1. 首页未满页（offset == 0 && rows.size() < size）：跳过 countListed，仅执行 1 次主查询 + 1 次规格批量查询
            executedSql.clear();
            var partialFirstPage = storage.findListedCards(merchantId, null, null, sort, StorefrontFilter.NONE, new PageWindow(0, 10));
            List<String> partialSqls = List.copyOf(executedSql);

            assertThat(partialFirstPage.totalElements()).isEqualTo(4);
            assertThat(partialFirstPage.content().stream().map(ProductPersistencePort.ProductCard::id).toList())
                    .containsExactlyElementsOf(expectedIds);
            assertThat(partialSqls).hasSize(2);
            assertThat(partialSqls).noneMatch(sql -> sql.toLowerCase(Locale.ROOT).startsWith("select count(*)"));
            String productSql = partialSqls.getFirst().toLowerCase(Locale.ROOT);
            assertThat(productSql)
                    .contains("product_storefront_metrics")
                    .doesNotContain("count(*) over()")
                    .doesNotContain("lateral")
                    .doesNotContain("select min(")
                    .doesNotContain("order_line")
                    .doesNotContain("shop_order")
                    .doesNotContain("product_favorite")
                    .doesNotContain("product_evaluation");

            // 2. 首页刚好满页（rows.size() == size）：回查 countListed 获取精确总数
            executedSql.clear();
            var fullFirstPage = storage.findListedCards(merchantId, null, null, sort, StorefrontFilter.NONE, new PageWindow(0, 2));
            List<String> fullSqls = List.copyOf(executedSql);

            assertThat(fullFirstPage.totalElements()).isEqualTo(4);
            assertThat(fullFirstPage.content().stream().map(ProductPersistencePort.ProductCard::id).toList())
                    .containsExactlyElementsOf(expectedIds.subList(0, 2));
            assertThat(fullSqls).hasSize(3);
            assertThat(fullSqls.getFirst().toLowerCase(Locale.ROOT)).doesNotContain("count(*) over()");
            assertThat(fullSqls).anyMatch(sql -> sql.toLowerCase(Locale.ROOT).startsWith("select count(*)"));

            // 3. 非零偏移尾页（offset > 0 && rows.size() < size）：通过 countListed 返回准确总数，且尾页顺序正确（含 NULLS LAST）
            executedSql.clear();
            var partialSecondPage = storage.findListedCards(merchantId, null, null, sort, StorefrontFilter.NONE, new PageWindow(1, 3));
            List<String> secondSqls = List.copyOf(executedSql);

            assertThat(partialSecondPage.totalElements()).isEqualTo(4);
            assertThat(partialSecondPage.content().stream().map(ProductPersistencePort.ProductCard::id).toList())
                    .containsExactly(expectedIds.get(3));
            assertThat(secondSqls).hasSize(3);
            assertThat(secondSqls).anyMatch(sql -> sql.toLowerCase(Locale.ROOT).startsWith("select count(*)"));

            // 4. 非零偏移越界页（offset > 0 返回 0 行）：回退 countListed 报告准确总数，无规格查询
            executedSql.clear();
            var beyondEnd = storage.findListedCards(merchantId, null, null, sort, StorefrontFilter.NONE, new PageWindow(5, 2));
            assertThat(beyondEnd.totalElements()).isEqualTo(4);
            assertThat(beyondEnd.content()).isEmpty();
            assertThat(executedSql).hasSize(2);
            assertThat(executedSql.getLast().toLowerCase(Locale.ROOT)).startsWith("select count(*)");
        }

        // 积分口径价格排序同样走 product_storefront_metrics.min_points_price，无窗口函数与相关子查询
        StorefrontFilter pointsFilter = new StorefrontFilter(StorefrontCurrency.POINTS, null, null, false);
        for (StorefrontSort sort : List.of(StorefrontSort.PRICE_ASC, StorefrontSort.PRICE_DESC)) {
            executedSql.clear();
            var pointsPage = storage.findListedCards(merchantId, null, null, sort, pointsFilter, new PageWindow(0, 2));
            assertThat(pointsPage.totalElements()).isEqualTo(1);
            assertThat(pointsPage.content().stream().map(ProductPersistencePort.ProductCard::id).toList())
                    .containsExactly(p4PointsOnly);
            List<String> productQueries = executedSql.stream()
                    .filter(sql -> sql.toLowerCase(Locale.ROOT).contains("from commerce.product "))
                    .toList();
            assertThat(productQueries).hasSize(1);
            assertThat(productQueries.getFirst().toLowerCase(Locale.ROOT))
                    .contains("product_storefront_metrics")
                    .contains("min_points_price")
                    .doesNotContain("count(*) over()")
                    .doesNotContain("select min(");
            assertThat(executedSql).noneMatch(sql -> sql.toLowerCase(Locale.ROOT).startsWith("select count(*)"));
        }

        // 第 0 页无匹配结果：仅执行 1 次查询，不回退 countListed
        executedSql.clear();
        var emptyPage0 = storage.findListedCards(merchantId, null, "不存在的关键词xyz",
                StorefrontSort.SALES_DESC, StorefrontFilter.NONE, new PageWindow(0, 2));
        assertThat(emptyPage0.totalElements()).isEqualTo(0);
        assertThat(emptyPage0.content()).isEmpty();
        assertThat(executedSql).hasSize(1);
        assertThat(executedSql).noneMatch(sql -> sql.toLowerCase(Locale.ROOT).startsWith("select count(*)"));
    }

    @Test
    void priceSortNullsLastAndProductIdTieBreakingForCashPointsAndZeroSkuProducts() {
        long cashTiedFirst = listed("现金同价A", null, rootCategoryId, new BigDecimal("20.00"), null);
        long cashTiedSecond = listed("现金同价B", null, rootCategoryId, new BigDecimal("20.00"), null);
        long cashExpensive = listed("现金高价", null, rootCategoryId, new BigDecimal("50.00"), null);
        long pointsOnlyFirst = listed("纯积分A", null, rootCategoryId, null, 200L);
        long pointsOnlySecond = listed("纯积分B", null, rootCategoryId, null, 200L);
        long zeroSku = insertListedWithoutSku("零规格商品");

        assertThat(cashTiedFirst).isLessThan(cashTiedSecond);
        assertThat(pointsOnlyFirst).isLessThan(pointsOnlySecond);
        assertThat(pointsOnlySecond).isLessThan(zeroSku);

        // 现金升序与降序：同价按 p.id ASC，纯积分与零规格（min_cash_price IS NULL）均 NULLS LAST 且按 p.id ASC
        assertThat(cardTitles(storage.findListedCards(merchantId, null, null,
                StorefrontSort.PRICE_ASC, StorefrontFilter.NONE, new PageWindow(0, 20))))
                .containsExactly("现金同价A", "现金同价B", "现金高价", "纯积分A", "纯积分B", "零规格商品");
        assertThat(cardTitles(storage.findListedCards(merchantId, null, null,
                StorefrontSort.PRICE_DESC, StorefrontFilter.NONE, new PageWindow(0, 20))))
                .containsExactly("现金高价", "现金同价A", "现金同价B", "纯积分A", "纯积分B", "零规格商品");

        // 积分升序与降序（带 POINTS 筛选只返回含在售积分规格的商品；同积分价按 p.id ASC）
        long pointsHigh = listed("纯积分高价", null, rootCategoryId, null, 800L);
        assertThat(pointsOnlySecond).isLessThan(pointsHigh);
        StorefrontFilter pointsOnly = new StorefrontFilter(StorefrontCurrency.POINTS, null, null, false);
        assertThat(cardTitles(storage.findListedCards(merchantId, null, null,
                StorefrontSort.PRICE_ASC, pointsOnly, new PageWindow(0, 20))))
                .containsExactly("纯积分A", "纯积分B", "纯积分高价");
        assertThat(cardTitles(storage.findListedCards(merchantId, null, null,
                StorefrontSort.PRICE_DESC, pointsOnly, new PageWindow(0, 20))))
                .containsExactly("纯积分高价", "纯积分A", "纯积分B");

        // 验证预计算指标列值：现金/积分互斥列及零规格商品均为 NULL
        assertThat(queryMinCashPrice(cashTiedFirst)).isEqualByComparingTo("20.00");
        assertThat(queryMinPointsPrice(cashTiedFirst)).isNull();
        assertThat(queryMinCashPrice(pointsOnlyFirst)).isNull();
        assertThat(queryMinPointsPrice(pointsOnlyFirst)).isEqualTo(200L);
        assertThat(queryMinCashPrice(zeroSku)).isNull();
        assertThat(queryMinPointsPrice(zeroSku)).isNull();
    }

    @Test
    void skuInsertRepriceDeactivateMoveAndDeleteSyncMinPriceMetricsWithoutTouchingProductVersion() {
        long productA = listed("触发器商品A", null, rootCategoryId, new BigDecimal("50.00"), 500L);
        long productB = listed("触发器商品B", null, rootCategoryId, new BigDecimal("30.00"), 300L);
        long initialVersionA = queryProductVersion(productA);
        long initialVersionB = queryProductVersion(productB);

        assertThat(queryMinCashPrice(productA)).isEqualByComparingTo("50.00");
        assertThat(queryMinPointsPrice(productA)).isEqualTo(500L);
        assertThat(cardTitles(storage.findListedCards(merchantId, null, null,
                StorefrontSort.PRICE_ASC, StorefrontFilter.NONE, new PageWindow(0, 20))))
                .containsExactly("触发器商品B", "触发器商品A");

        // 1. 插入更低价的停用规格不影响最低价
        executeSql("INSERT INTO commerce.product_sku (product_id, display_name, price_amount, price_points, stock_quantity, is_active)"
                + " VALUES (" + productA + ", '停用低价款', 5.00, 50, 10, false)");
        assertThat(queryMinCashPrice(productA)).isEqualByComparingTo("50.00");
        assertThat(queryMinPointsPrice(productA)).isEqualTo(500L);

        // 2. 插入更低价的在售规格 -> 立即拉低最低现金价与最低积分价，商品A排到商品B前面
        executeSql("INSERT INTO commerce.product_sku (product_id, display_name, price_amount, price_points, stock_quantity, is_active)"
                + " VALUES (" + productA + ", '特惠款', 15.00, 150, 10, true)");
        assertThat(queryMinCashPrice(productA)).isEqualByComparingTo("15.00");
        assertThat(queryMinPointsPrice(productA)).isEqualTo(150L);
        assertThat(cardTitles(storage.findListedCards(merchantId, null, null,
                StorefrontSort.PRICE_ASC, StorefrontFilter.NONE, new PageWindow(0, 20))))
                .containsExactly("触发器商品A", "触发器商品B");

        // 3. 调高特惠款价格 -> 最低价相应上调，且仍排在商品B之后
        executeSql("UPDATE commerce.product_sku SET price_amount = 40.00, price_points = 400"
                + " WHERE product_id = " + productA + " AND display_name = '特惠款'");
        assertThat(queryMinCashPrice(productA)).isEqualByComparingTo("40.00");
        assertThat(queryMinPointsPrice(productA)).isEqualTo(400L);
        assertThat(cardTitles(storage.findListedCards(merchantId, null, null,
                StorefrontSort.PRICE_ASC, StorefrontFilter.NONE, new PageWindow(0, 20))))
                .containsExactly("触发器商品B", "触发器商品A");

        // 4. 停用特惠款 -> 回退到原标准款 50.00 / 500
        executeSql("UPDATE commerce.product_sku SET is_active = false"
                + " WHERE product_id = " + productA + " AND display_name = '特惠款'");
        assertThat(queryMinCashPrice(productA)).isEqualByComparingTo("50.00");
        assertThat(queryMinPointsPrice(productA)).isEqualTo(500L);

        // 5. 将商品A的最后一个在售规格停用 -> 最低价归为 NULL，商品A在价格排序下沉底
        executeSql("UPDATE commerce.product_sku SET is_active = false"
                + " WHERE product_id = " + productA + " AND display_name = '标准款'");
        assertThat(queryMinCashPrice(productA)).isNull();
        assertThat(queryMinPointsPrice(productA)).isNull();
        assertThat(cardTitles(storage.findListedCards(merchantId, null, null,
                StorefrontSort.PRICE_ASC, StorefrontFilter.NONE, new PageWindow(0, 20))))
                .containsExactly("触发器商品B", "触发器商品A");
        assertThat(cardTitles(storage.findListedCards(merchantId, null, null,
                StorefrontSort.PRICE_DESC, StorefrontFilter.NONE, new PageWindow(0, 20))))
                .containsExactly("触发器商品B", "触发器商品A");

        // 6. 重新启用并迁移规格的 product_id（B -> A）：两个商品的指标都同步重算
        executeSql("UPDATE commerce.product_sku SET product_id = " + productA
                + " WHERE product_id = " + productB + " AND display_name = '标准款'");
        assertThat(queryMinCashPrice(productA)).isEqualByComparingTo("30.00");
        assertThat(queryMinPointsPrice(productA)).isEqualTo(300L);
        assertThat(queryMinCashPrice(productB)).isNull();
        assertThat(queryMinPointsPrice(productB)).isNull();

        // 7. 删除商品A仅剩的在售规格 -> 最低价再次归为 NULL
        executeSql("DELETE FROM commerce.product_sku WHERE product_id = " + productA + " AND is_active = true");
        assertThat(queryMinCashPrice(productA)).isNull();
        assertThat(queryMinPointsPrice(productA)).isNull();

        // 8. 整个过程不触碰 commerce.product 行，@Version 乐观锁版本保持不变
        assertThat(queryProductVersion(productA)).isEqualTo(initialVersionA);
        assertThat(queryProductVersion(productB)).isEqualTo(initialVersionB);
    }

    @Test
    void latestSortUsesDynamicPredicatesAndEarlyStopPaginationWithoutWindowCount() {
        long oldest = listedAt("最新排序-最旧", null, rootCategoryId, new BigDecimal("10.00"), null, FIXED_NOW.minusSeconds(300));
        long middle = listedAt("最新排序-中间", null, rootCategoryId, new BigDecimal("20.00"), null, FIXED_NOW.minusSeconds(200));
        long tieFirst = listedAt("最新排序-同刻先", null, rootCategoryId, new BigDecimal("30.00"), null, FIXED_NOW.minusSeconds(100));
        long tieSecond = listedAt("最新排序-同刻后", null, rootCategoryId, new BigDecimal("40.00"), null, FIXED_NOW.minusSeconds(100));
        assertThat(tieFirst).isLessThan(tieSecond);

        // 1. 首页未满页（offset == 0 && rows.size() < size）：跳过 countListed，仅执行 1 次主查询 + 1 次规格批量查询
        executedSql.clear();
        var partialFirstPage = storage.findListedCards(merchantId, null, null,
                StorefrontSort.LATEST, StorefrontFilter.NONE, new PageWindow(0, 10));
        List<String> partialSqls = List.copyOf(executedSql);
        assertThat(partialFirstPage.totalElements()).isEqualTo(4);
        assertThat(partialFirstPage.content().stream().map(ProductPersistencePort.ProductCard::id).toList())
                .containsExactly(tieSecond, tieFirst, middle, oldest);
        assertThat(partialSqls).hasSize(2);
        assertThat(partialSqls).noneMatch(sql -> sql.toLowerCase(Locale.ROOT).startsWith("select count(*)"));
        String productSql = partialSqls.getFirst().toLowerCase(Locale.ROOT);
        assertThat(productSql)
                .contains("from commerce.product p")
                .contains("p.merchant_id =")
                .contains("order by p.listed_at desc, p.id desc")
                .doesNotContain("count(*) over()")
                .doesNotContain("is null or")
                .doesNotContain("p.category_id in")
                .doesNotContain("like")
                .doesNotContain("commerce.product_sku");

        // 2. 首页无匹配结果：跳过 countListed 与规格查询，仅执行 1 次主查询
        executedSql.clear();
        var emptyFirstPage = storage.findListedCards(merchantId, null, "不存在的关键词xyz",
                StorefrontSort.LATEST, StorefrontFilter.NONE, new PageWindow(0, 10));
        assertThat(emptyFirstPage.totalElements()).isEqualTo(0);
        assertThat(emptyFirstPage.content()).isEmpty();
        assertThat(executedSql).hasSize(1);
        assertThat(executedSql).noneMatch(sql -> sql.toLowerCase(Locale.ROOT).startsWith("select count(*)"));

        // 3. 首页刚好满页（rows.size() == size）：回查 countListed 获取精确总数
        executedSql.clear();
        var fullFirstPage = storage.findListedCards(merchantId, null, null,
                StorefrontSort.LATEST, StorefrontFilter.NONE, new PageWindow(0, 2));
        List<String> fullSqls = List.copyOf(executedSql);
        assertThat(fullFirstPage.totalElements()).isEqualTo(4);
        assertThat(fullFirstPage.content().stream().map(ProductPersistencePort.ProductCard::id).toList())
                .containsExactly(tieSecond, tieFirst);
        assertThat(fullSqls).hasSize(3);
        assertThat(fullSqls).anyMatch(sql -> sql.toLowerCase(Locale.ROOT).startsWith("select count(*)"));

        // 4. 非零偏移页：无论满页还是尾页均通过 countListed 返回准确总数
        executedSql.clear();
        var secondPage = storage.findListedCards(merchantId, null, null,
                StorefrontSort.LATEST, StorefrontFilter.NONE, new PageWindow(1, 3));
        assertThat(secondPage.totalElements()).isEqualTo(4);
        assertThat(secondPage.content().stream().map(ProductPersistencePort.ProductCard::id).toList())
                .containsExactly(oldest);
        assertThat(executedSql).anyMatch(sql -> sql.toLowerCase(Locale.ROOT).startsWith("select count(*)"));

        // 5. 非零偏移越界页：返回空列表并由 countListed 报告准确总数（无规格查询）
        executedSql.clear();
        var beyondEnd = storage.findListedCards(merchantId, null, null,
                StorefrontSort.LATEST, StorefrontFilter.NONE, new PageWindow(5, 2));
        assertThat(beyondEnd.totalElements()).isEqualTo(4);
        assertThat(beyondEnd.content()).isEmpty();
        assertThat(executedSql).hasSize(2);
        assertThat(executedSql.getLast().toLowerCase(Locale.ROOT)).startsWith("select count(*)");

        // 6. 验证 V195 商户维度部分索引已存在于 commerce.product
        assertThat(queryIndexDefinition("commerce", "product", "idx_product_merchant_listed_latest"))
                .isNotNull()
                .contains("merchant_id, listed_at DESC, id DESC")
                .contains("LISTED");
    }

    @Test
    void latestSortDynamicFiltersCoverMerchantCategoryKeywordAndSkuCombinations() {
        insertProbeUser(9953L);
        long otherMerchantId = insertMerchant(9953L, "ACTIVE");
        try {
            long cashInStock = listedAt("精选100%_立牌", "限量A_B副标", rootCategoryId,
                    new BigDecimal("49.00"), null, FIXED_NOW.minusSeconds(10));
            long cashSoldOut = listedAt("精选100%_售罄", "限量A_B副标", childCategoryId,
                    new BigDecimal("49.00"), null, FIXED_NOW.minusSeconds(20));
            executeSql("UPDATE commerce.product_sku SET stock_quantity = 0 WHERE product_id = " + cashSoldOut);
            long pointsUnlimited = listedAt("精选100%_积分", "限量A_B副标", childCategoryId,
                    null, 300L, FIXED_NOW.minusSeconds(30));
            executeSql("UPDATE commerce.product_sku SET stock_quantity = NULL WHERE product_id = " + pointsUnlimited);
            long wildcardTrap = listedAt("精选1000X立牌", "限量AXB副标", rootCategoryId,
                    new BigDecimal("49.00"), null, FIXED_NOW.minusSeconds(5));
            long otherCategory = listedAt("精选100%_别类", "限量A_B副标", otherCategoryId,
                    new BigDecimal("49.00"), null, FIXED_NOW.minusSeconds(1));

            Product otherMerchantProduct = Product.draft(otherMerchantId,
                    new ProductListing("精选100%_别店", "限量A_B副标", null, null, rootCategoryId), ProductMedia.empty());
            otherMerchantProduct.addSku(ProductSku.create(null, "标准款",
                    new SkuPricing(new BigDecimal("49.00"), 300L, null), 10, 0, null));
            otherMerchantProduct.submitForListing(false, FIXED_NOW);
            long otherShopId = storage.save(otherMerchantProduct).id();

            // 空 categoryIds 列表等同于不过滤分类，且不拼出 category_id IN 子句
            executedSql.clear();
            var emptyCategoryListPage = storage.findListedCards(merchantId, List.of(), null,
                    StorefrontSort.LATEST, StorefrontFilter.NONE, new PageWindow(0, 20));
            assertThat(emptyCategoryListPage.totalElements()).isEqualTo(5);
            assertThat(emptyCategoryListPage.content().stream().map(ProductPersistencePort.ProductCard::id).toList())
                    .containsExactly(otherCategory, wildcardTrap, cashInStock, cashSoldOut, pointsUnlimited);
            assertThat(executedSql.getFirst().toLowerCase(Locale.ROOT)).doesNotContain("category_id in");

            // 商户隔离：指定 merchantId 不含 otherShopId，指定 otherMerchantId 仅含 otherShopId
            var otherShopPage = storage.findListedCards(otherMerchantId, List.of(rootCategoryId), "100%_",
                    StorefrontSort.LATEST, StorefrontFilter.NONE, new PageWindow(0, 20));
            assertThat(otherShopPage.totalElements()).isEqualTo(1);
            assertThat(otherShopPage.content().stream().map(ProductPersistencePort.ProductCard::id).toList())
                    .containsExactly(otherShopId);

            // 关键词 % 与 _ 转义 + 分类列表 + 现金区间 + 有货组合筛选
            StorefrontFilter cashInStockFilter = new StorefrontFilter(
                    StorefrontCurrency.CASH, new BigDecimal("20"), new BigDecimal("80"), true);
            var combinedCashPage = storage.findListedCards(merchantId, List.of(rootCategoryId, childCategoryId), "100%_",
                    StorefrontSort.LATEST, cashInStockFilter, new PageWindow(0, 20));
            assertThat(combinedCashPage.totalElements()).isEqualTo(1);
            assertThat(combinedCashPage.content().stream().map(ProductPersistencePort.ProductCard::id).toList())
                    .containsExactly(cashInStock);

            // 副标题大小写不敏感 + _ 字面量匹配 + 积分区间 + 有货（含不限量库存 NULL）
            StorefrontFilter pointsInStockFilter = new StorefrontFilter(
                    StorefrontCurrency.POINTS, new BigDecimal("200"), new BigDecimal("400"), true);
            var combinedPointsPage = storage.findListedCards(merchantId, List.of(rootCategoryId, childCategoryId), "a_b",
                    StorefrontSort.LATEST, pointsInStockFilter, new PageWindow(0, 20));
            assertThat(combinedPointsPage.totalElements()).isEqualTo(1);
            assertThat(combinedPointsPage.content().stream().map(ProductPersistencePort.ProductCard::id).toList())
                    .containsExactly(pointsUnlimited);

            // 超出 Long.MAX_VALUE 的积分下限直接短路返回空页
            StorefrontFilter overflowPoints = new StorefrontFilter(
                    StorefrontCurrency.POINTS, BigDecimal.valueOf(Long.MAX_VALUE).add(BigDecimal.ONE), null, false);
            var overflowPage = storage.findListedCards(merchantId, null, null,
                    StorefrontSort.LATEST, overflowPoints, new PageWindow(0, 20));
            assertThat(overflowPage.totalElements()).isEqualTo(0);
            assertThat(overflowPage.content()).isEmpty();
        } finally {
            executeSql("DELETE FROM commerce.product_sku WHERE product_id IN"
                    + " (SELECT id FROM commerce.product WHERE merchant_id = " + otherMerchantId + ")");
            executeSql("DELETE FROM commerce.product WHERE merchant_id = " + otherMerchantId);
            executeSql("DELETE FROM commerce.merchant WHERE id = " + otherMerchantId);
        }
    }

    private long listedAt(String title, String subtitle, Long categoryId, BigDecimal cash, Long points, Instant listedAt) {
        Product product = Product.draft(merchantId,
                new ProductListing(title, subtitle, null, null, categoryId), ProductMedia.empty());
        product.addSku(ProductSku.create(null, "标准款", new SkuPricing(cash, points, null), 100, 0, null));
        product.submitForListing(false, listedAt);
        return storage.save(product).id();
    }

    private void insertProbeUser(long userId) {
        executeSql("INSERT INTO identity.user_account (id, password, role, status, created_at,"
                + " updated_at, username, version, token_version)"
                + " VALUES (" + userId + ", 'x', 'USER', 1, now(), now(), 'storefront_probe_" + userId + "', 0, 1)");
    }

    private void insertOrderLine(String orderNo, String status, long productId, int quantity) {
        String paidAt = switch (status) {
            case "PAID", "SHIPPED", "FULFILLED", "REFUNDED" -> "now()";
            default -> "NULL";
        };
        String paymentMethod = switch (status) {
            case "PAID", "SHIPPED", "FULFILLED", "REFUNDED" -> "'BALANCE'";
            default -> "NULL";
        };
        String cancelledAt = "CANCELLED".equals(status) ? "now()" : "NULL";
        String cancelReason = "CANCELLED".equals(status) ? "'test cancel'" : "NULL";
        long orderId;
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO commerce.shop_order"
                    + " (order_no, buyer_user_id, merchant_id, status, total_amount, total_points,"
                    + " payment_method, paid_at, cancelled_at, cancel_reason)"
                    + " VALUES ('" + orderNo + "', " + OWNER_ID + ", " + merchantId + ", '" + status + "',"
                    + " " + (10 * quantity) + ".00, 0, " + paymentMethod + ", " + paidAt + ", " + cancelledAt + ", "
                    + cancelReason + ") RETURNING id");
            try (ResultSet rs = statement.getResultSet()) {
                rs.next();
                orderId = rs.getLong(1);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException(exception.getMessage(), exception);
        }
        executeSql("INSERT INTO commerce.order_line"
                + " (order_id, product_id, product_title, sku_name, unit_price_amount, quantity, line_total_amount, line_total_points)"
                + " VALUES (" + orderId + ", " + productId + ", '测试商品', '标准款', 10.00, " + quantity + ", "
                + (10 * quantity) + ".00, 0)");
    }

    private void insertFavorite(long userId, long productId) {
        executeSql("INSERT INTO commerce.product_favorite (user_id, product_id) VALUES (" + userId + ", " + productId + ")");
    }

    private void insertEvaluation(long productId, long authorUserId, int score, boolean hidden) {
        String hiddenAt = hidden ? "now()" : "NULL";
        String hiddenReason = hidden ? "'moderated'" : "NULL";
        executeSql("INSERT INTO commerce.product_evaluation"
                + " (product_id, author_user_id, score, content, is_anonymous, is_system_default, hidden_at, hidden_reason)"
                + " VALUES (" + productId + ", " + authorUserId + ", " + score + ", '评价正文', false, false, "
                + hiddenAt + ", " + hiddenReason + ")");
    }

    private PageResult<ProductPersistencePort.ProductCard> storefrontPage(List<Long> categoryIds, String keyword,
                                                                          StorefrontSort sort, int page, int size) {
        return storage.findListedCards(categoryIds, keyword, sort, new PageWindow(page, size));
    }

    private static List<String> titles(PageResult<ProductPersistencePort.ProductCard> page) {
        return cardTitles(page);
    }

    private static List<String> cardTitles(PageResult<ProductPersistencePort.ProductCard> page) {
        return page.content().stream().map(ProductPersistencePort.ProductCard::title).toList();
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
        return insertMerchant(OWNER_ID, "ACTIVE");
    }

    private long insertMerchant(long ownerUserId, String status) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO commerce.merchant (owner_user_id, display_name, status)"
                    + " VALUES (" + ownerUserId + ", '店面查询测试商户', '" + status + "') RETURNING id");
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
        return insertCategory(parentId, slug, displayName, 0);
    }

    private long insertCategory(Long parentId, String slug, String displayName, int position) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO commerce.product_category (parent_id, slug, display_name, position)"
                    + " VALUES (" + parentId + ", '" + slug + "', '" + displayName + "', " + position + ") RETURNING id");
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

    private long insertOrder(String orderNo, String status) {
        String paidAt = switch (status) {
            case "PAID", "SHIPPED", "FULFILLED", "REFUNDED" -> "now()";
            default -> "NULL";
        };
        String paymentMethod = switch (status) {
            case "PAID", "SHIPPED", "FULFILLED", "REFUNDED" -> "'BALANCE'";
            default -> "NULL";
        };
        String cancelledAt = "CANCELLED".equals(status) ? "now()" : "NULL";
        String cancelReason = "CANCELLED".equals(status) ? "'test cancel'" : "NULL";
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO commerce.shop_order"
                    + " (order_no, buyer_user_id, merchant_id, status, total_amount, total_points,"
                    + " payment_method, paid_at, cancelled_at, cancel_reason)"
                    + " VALUES ('" + orderNo + "', " + OWNER_ID + ", " + merchantId + ", '" + status + "',"
                    + " 100.00, 0, " + paymentMethod + ", " + paidAt + ", " + cancelledAt + ", "
                    + cancelReason + ") RETURNING id");
            try (ResultSet rs = statement.getResultSet()) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException(exception.getMessage(), exception);
        }
    }

    private void insertOrderLineRow(long orderId, Long productId, int quantity) {
        String productIdSql = productId == null ? "NULL" : Long.toString(productId);
        executeSql("INSERT INTO commerce.order_line"
                + " (order_id, product_id, product_title, sku_name, unit_price_amount, quantity, line_total_amount, line_total_points)"
                + " VALUES (" + orderId + ", " + productIdSql + ", '测试商品', '标准款', 10.00, " + quantity + ", "
                + (10 * quantity) + ".00, 0)");
    }

    private long querySoldQty(long productId) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT COALESCE((SELECT sold_qty FROM commerce.product_storefront_metrics WHERE product_id = "
                             + productId + "), 0)")) {
            rs.next();
            return rs.getLong(1);
        } catch (SQLException exception) {
            throw new IllegalStateException(exception.getMessage(), exception);
        }
    }

    private BigDecimal queryAvgScore(long productId) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT avg_score FROM commerce.product_storefront_metrics WHERE product_id = " + productId)) {
            if (!rs.next()) return null;
            return rs.getBigDecimal(1);
        } catch (SQLException exception) {
            throw new IllegalStateException(exception.getMessage(), exception);
        }
    }

    private long insertListedWithoutSku(String title) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO commerce.product (merchant_id, category_id, title, status, listed_at)"
                    + " VALUES (" + merchantId + ", " + rootCategoryId + ", '" + title + "', 'LISTED', now()) RETURNING id");
            try (ResultSet rs = statement.getResultSet()) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException(exception.getMessage(), exception);
        }
    }

    private BigDecimal queryMinCashPrice(long productId) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT min_cash_price FROM commerce.product_storefront_metrics WHERE product_id = " + productId)) {
            if (!rs.next()) return null;
            return rs.getBigDecimal(1);
        } catch (SQLException exception) {
            throw new IllegalStateException(exception.getMessage(), exception);
        }
    }

    private Long queryMinPointsPrice(long productId) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT min_points_price FROM commerce.product_storefront_metrics WHERE product_id = " + productId)) {
            if (!rs.next()) return null;
            long value = rs.getLong(1);
            return rs.wasNull() ? null : value;
        } catch (SQLException exception) {
            throw new IllegalStateException(exception.getMessage(), exception);
        }
    }

    private String queryIndexDefinition(String schema, String table, String indexName) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT indexdef FROM pg_indexes WHERE schemaname = '" + schema
                             + "' AND tablename = '" + table + "' AND indexname = '" + indexName + "'")) {
            return rs.next() ? rs.getString(1) : null;
        } catch (SQLException exception) {
            throw new IllegalStateException(exception.getMessage(), exception);
        }
    }

    private long queryProductVersion(long productId) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT version FROM commerce.product WHERE id = " + productId)) {
            rs.next();
            return rs.getLong(1);
        } catch (SQLException exception) {
            throw new IllegalStateException(exception.getMessage(), exception);
        }
    }

    private static DataSource inspectingDataSource(DataSource delegate, StatementInspector inspector) {
        return (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    Object result = method.invoke(delegate, args);
                    if ("getConnection".equals(method.getName()) && result instanceof Connection connection) {
                        return Proxy.newProxyInstance(
                                Connection.class.getClassLoader(),
                                new Class<?>[]{Connection.class},
                                (connProxy, connMethod, connArgs) -> {
                                    if ("prepareStatement".equals(connMethod.getName())
                                            && connArgs != null && connArgs.length > 0 && connArgs[0] instanceof String sql) {
                                        inspector.inspect(sql);
                                    }
                                    return connMethod.invoke(connection, connArgs);
                                });
                    }
                    return result;
                });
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
