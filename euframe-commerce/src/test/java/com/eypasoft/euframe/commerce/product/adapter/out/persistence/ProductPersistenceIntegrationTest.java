package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import com.eypasoft.euframe.commerce.product.domain.ProductMedia;
import com.eypasoft.euframe.commerce.domain.ProductStatus;
import com.eypasoft.euframe.commerce.product.application.StorefrontSort;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductPersistencePort;
import com.eypasoft.euframe.commerce.product.domain.Product;
import com.eypasoft.euframe.commerce.product.domain.ProductListing;
import com.eypasoft.euframe.commerce.product.domain.ProductSku;
import com.eypasoft.euframe.commerce.product.domain.SkuPricing;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;

/**
 * 商品聚合在真实 PostgreSQL 上的持久化语义。
 *
 * <p>特意跑真库而不是内存库：本用例要证的几件事——{@code numeric(19,2)} 的精度不丢、
 * 规格随商品级联删除、"价格必须大于 0" 与 "至少要有一个价格" 这些 CHECK 约束真的在拦——
 * 在 H2 上要么不支持要么行为不同，绿灯会是假的。</p>
 */
class ProductPersistenceIntegrationTest {

    private static final long OWNER_ID = 9931L;
    private static final long REVIEWER_ID = 9932L;
    private static final Instant FIXED_NOW = Instant.parse("2026-09-20T12:00:00Z");

    private EntityManagerFactory entityManagerFactory;
    private ProductPersistencePort storage;
    private long merchantId;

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

        for (long id : new long[]{OWNER_ID, REVIEWER_ID}) {
            executeSql("INSERT INTO identity.user_account (id, password, role, status, created_at,"
                    + " updated_at, username, version, token_version)"
                    + " VALUES (" + id + ", 'x', 'USER', 1, now(), now(), 'product_probe_" + id + "', 0, 1)");
        }
        merchantId = insertMerchant();
    }

    @AfterEach
    void tearDown() {
        // 顺序即依赖方向：规格引用商品、商品引用商户、商户引用账号。
        executeSql("DELETE FROM commerce.product_sku WHERE product_id IN"
                + " (SELECT id FROM commerce.product WHERE merchant_id = " + merchantId + ")");
        executeSql("DELETE FROM commerce.product WHERE merchant_id = " + merchantId);
        executeSql("DELETE FROM commerce.merchant WHERE owner_user_id = " + OWNER_ID);
        executeSql("DELETE FROM identity.user_account WHERE id IN (" + OWNER_ID + ", " + REVIEWER_ID + ")");
        entityManagerFactory.close();
    }

    @Test
    void savingAssignsIdsToTheProductAndEverySku() {
        Product draft = Product.draft(merchantId, listing("亚克力立牌"), ProductMedia.empty());
        draft.addSku(sku("标准款", new BigDecimal("39.90"), null, 100));
        draft.addSku(sku("豪华款", new BigDecimal("59.90"), null, 20));

        Product saved = storage.save(draft);

        assertThat(saved.id()).isPositive();
        assertThat(saved.skus()).hasSize(2)
                .allSatisfy(s -> assertThat(s.id()).isPositive());
    }

    @Test
    void purchaseProjectionLoadsOnlyRequestedSkusWithExactPricesAndSnapshotImages() {
        Product draft = Product.draft(merchantId, listing("批量购买投影"), ProductMedia.empty());
        draft.addSku(ProductSku.create(null, "标准款", new SkuPricing(new BigDecimal("39.90"), 100L, null),
                5, 0, "https://example.test/sku.png"));
        draft.addSku(sku("其他规格", new BigDecimal("59.90"), null, 20));
        Product saved = storage.save(draft);
        long requestedId = saved.skus().getFirst().id();
        var result = storage.findPurchaseSkus(List.of(requestedId, requestedId, Long.MAX_VALUE));
        assertThat(result).containsOnlyKeys(requestedId);
        var purchase = result.get(requestedId);
        assertThat(purchase.productId()).isEqualTo(saved.id());
        assertThat(purchase.sku().pricing().amount()).isEqualByComparingTo("39.90");
        assertThat(purchase.sku().pricing().points()).isEqualTo(100L);
        assertThat(purchase.snapshotImage()).isEqualTo("https://example.test/sku.png");
        assertThat(purchase.sku().stockQuantity()).isEqualTo(5);
    }

    @Test
    void moneyKeepsTwoDecimalPlacesThroughTheRoundTrip() {
        Product draft = Product.draft(merchantId, listing("亚克力立牌"), ProductMedia.empty());
        draft.addSku(ProductSku.create(null, "标准款",
                new SkuPricing(new BigDecimal("99999.99"), null, new BigDecimal("100000.00")),
                5, 0, null));

        Product reloaded = storage.findById(storage.save(draft).id()).orElseThrow();

        // numeric(19,2)：老站用 double(10,2)，浮点累加会在分位上出偏差，这里要确认没有沿用
        assertThat(reloaded.skus().getFirst().pricing().amount())
                .isEqualByComparingTo("99999.99");
        assertThat(reloaded.skus().getFirst().pricing().originalAmount())
                .isEqualByComparingTo("100000.00");
        assertThat(columnType("product_sku", "price_amount")).isEqualTo("numeric");
    }

    @Test
    void unlimitedStockIsStoredAsNullNotZero() {
        // 新建规格必须给库存；不限量只出现在 V84 之前建的规格上，这里直接写库模拟那样的旧数据
        long productId = storage.save(Product.draft(merchantId, listing("老商品"), ProductMedia.empty())).id();
        executeSql("INSERT INTO commerce.product_sku (product_id, display_name, price_points)"
                + " VALUES (" + productId + ", '老规格', 300)");

        Product reloaded = storage.findById(productId).orElseThrow();

        // 用"没有上界"表达不限量，"不限量但只剩 0 件"因此无法被写出来
        assertThat(reloaded.skus().getFirst().stockQuantity()).isNull();
        assertThat(reloaded.skus().getFirst().isUnlimitedStock()).isTrue();
    }

    @Test
    void skuImageSurvivesTheRoundTrip() {
        Product draft = Product.draft(merchantId, listing("亚克力立牌"), ProductMedia.empty());
        draft.addSku(ProductSku.create(null, "标准款",
                new SkuPricing(new BigDecimal("39.90"), null, null), 100, 0,
                "https://cdn.example.com/sku.png"));
        draft.addSku(ProductSku.create(null, "纯文字款",
                new SkuPricing(new BigDecimal("29.90"), null, null), 100, 0, null));

        Product reloaded = storage.findById(storage.save(draft).id()).orElseThrow();

        assertThat(reloaded.skus().get(0).imageUrl()).isEqualTo("https://cdn.example.com/sku.png");
        // 可空：纯文字规格不该被迫传图
        assertThat(reloaded.skus().get(1).imageUrl()).isNull();
    }

    @Test
    void savingAgainInsertsUpdatesAndDeletesSkusToMatchTheAggregate() {
        Product draft = Product.draft(merchantId, listing("亚克力立牌"), ProductMedia.empty());
        draft.addSku(sku("标准款", new BigDecimal("39.90"), null, 100));
        draft.addSku(sku("豪华款", new BigDecimal("59.90"), null, 20));
        Product saved = storage.save(draft);
        long keptSkuId = saved.skus().getFirst().id();
        long droppedSkuId = saved.skus().get(1).id();

        saved.repriceSku(keptSkuId, new SkuPricing(new BigDecimal("29.90"), null, null));
        saved.removeSku(droppedSkuId);
        saved.addSku(sku("典藏款", new BigDecimal("99.00"), null, 5));
        Product reloaded = storage.findById(storage.save(saved).id()).orElseThrow();

        assertThat(reloaded.skus()).hasSize(2);
        assertThat(reloaded.skus()).extracting(ProductSku::displayName)
                .containsExactlyInAnyOrder("标准款", "典藏款");
        assertThat(reloaded.skus().stream().filter(s -> s.id() == keptSkuId).findFirst().orElseThrow()
                .pricing().amount()).isEqualByComparingTo("29.90");
        assertThat(countRows("product_sku", reloaded.id())).isEqualTo(2);
    }

    @Test
    void deletingAProductTakesItsSkusWithIt() {
        Product draft = Product.draft(merchantId, listing("亚克力立牌"), ProductMedia.empty());
        draft.addSku(sku("标准款", new BigDecimal("39.90"), null, 100));
        long productId = storage.save(draft).id();

        storage.deleteById(productId);

        assertThat(storage.findById(productId)).isEmpty();
        assertThat(countRows("product_sku", productId)).isZero();
    }

    @Test
    void storefrontQueryOnlyReturnsListedProducts() {
        Product listed = Product.draft(merchantId, listing("在售的"), ProductMedia.empty());
        listed.addSku(sku("标准款", new BigDecimal("39.90"), null, 100));
        listed.submitForListing(false, FIXED_NOW);
        storage.save(listed);

        Product draft = Product.draft(merchantId, listing("还没上架的"), ProductMedia.empty());
        draft.addSku(sku("标准款", new BigDecimal("39.90"), null, 100));
        storage.save(draft);

        assertThat(storage.findListedCards(null, null, StorefrontSort.LATEST, new PageWindow(0, 20)).content())
                .extracting(ProductPersistencePort.ProductCard::title)
                .containsExactly("在售的");
    }

    @Test
    void merchantQueryCanFilterByStatusOrReturnEverything() {
        Product listed = Product.draft(merchantId, listing("在售的"), ProductMedia.empty());
        listed.addSku(sku("标准款", new BigDecimal("39.90"), null, 100));
        listed.submitForListing(false, FIXED_NOW);
        storage.save(listed);
        storage.save(Product.draft(merchantId, listing("草稿"), ProductMedia.empty()));

        assertThat(storage.findByMerchant(merchantId, null, new PageWindow(0, 20)).content()).hasSize(2);
        assertThat(storage.findByMerchant(merchantId, ProductStatus.LISTED, new PageWindow(0, 20)).content())
                .extracting(p -> p.listing().title()).containsExactly("在售的");
    }

    // ------------------------------------------------------------------
    // 数据库层的兜底：绕过领域层写入时，约束仍然必须拦下来
    // ------------------------------------------------------------------

    @Test
    void theDatabaseRefusesASkuWithNoPriceAtAll() {
        long productId = storage.save(Product.draft(
                merchantId, listing("亚克力立牌"), ProductMedia.empty())).id();

        assertThatThrownBy(() -> executeSql(
                "INSERT INTO commerce.product_sku (product_id, display_name, stock_quantity)"
                        + " VALUES (" + productId + ", '白给款', 1)"))
                .hasMessageContaining("ck_product_sku_has_price");
    }

    @Test
    void theDatabaseRefusesAPlatformTakedownWithoutAReason() {
        // 「已驳回/已下架但没人负责、没写理由」这种行不该存在
        assertThatThrownBy(() -> executeSql(
                "INSERT INTO commerce.product (merchant_id, title, status)"
                        + " VALUES (" + merchantId + ", '无理由下架', 'SUSPENDED')"))
                .hasMessageContaining("ck_product_reviewed");
    }

    @Test
    void theDatabaseRefusesAFreeSku() {
        long productId = storage.save(Product.draft(
                merchantId, listing("亚克力立牌"), ProductMedia.empty())).id();

        // 0 元的订单付不了款：绕过领域层写进来的也要拦下
        assertThatThrownBy(() -> executeSql(
                "INSERT INTO commerce.product_sku (product_id, display_name, price_amount, stock_quantity)"
                        + " VALUES (" + productId + ", '白送款', 0, 1)"))
                .hasMessageContaining("ck_product_sku_amount");
        assertThatThrownBy(() -> executeSql(
                "INSERT INTO commerce.product_sku (product_id, display_name, price_points, stock_quantity)"
                        + " VALUES (" + productId + ", '白送款', 0, 1)"))
                .hasMessageContaining("ck_product_sku_points");
    }

    @Test
    void theDatabaseRefusesAStrikethroughPriceBelowTheSellingPrice() {
        long productId = storage.save(Product.draft(
                merchantId, listing("亚克力立牌"), ProductMedia.empty())).id();

        assertThatThrownBy(() -> executeSql(
                "INSERT INTO commerce.product_sku (product_id, display_name, price_amount, original_amount)"
                        + " VALUES (" + productId + ", '误导款', 39.90, 19.90)"))
                .hasMessageContaining("ck_product_sku_original");
    }

    @Test
    void skuCodesAreUniqueWithinAProductButBlanksDoNotCollide() {
        long productId = storage.save(Product.draft(
                merchantId, listing("亚克力立牌"), ProductMedia.empty())).id();
        executeSql("INSERT INTO commerce.product_sku (product_id, sku_code, display_name, price_amount)"
                + " VALUES (" + productId + ", 'AC-001', '标准款', 39.90)");

        assertThatThrownBy(() -> executeSql(
                "INSERT INTO commerce.product_sku (product_id, sku_code, display_name, price_amount)"
                        + " VALUES (" + productId + ", 'AC-001', '撞号款', 49.90)"))
                .hasMessageContaining("uk_product_sku_code");

        // 部分唯一索引只覆盖非空编码：单规格商品不该被迫编一个号
        executeSql("INSERT INTO commerce.product_sku (product_id, display_name, price_amount)"
                + " VALUES (" + productId + ", '没编号一', 9.90)");
        executeSql("INSERT INTO commerce.product_sku (product_id, display_name, price_amount)"
                + " VALUES (" + productId + ", '没编号二', 9.90)");
        assertThat(countRows("product_sku", productId)).isEqualTo(3);
    }

    @Test
    void findsBriefsRegardlessOfStatusAndAnswersIsListedCheaply() {
        Product draft = Product.draft(
                merchantId,
                new ProductListing("还没上架的立牌", null, null, "https://example.test/draft-cover.png", null),
                ProductMedia.empty());
        draft.addSku(sku("默认", new BigDecimal("10.00"), null, 1));
        Product saved = storage.save(draft);

        // 后台列评价要标注"评的是哪件"，下架/草稿的商品也要取得到标题与封面
        assertThat(storage.findBriefs(List.of(saved.id(), 987_654_321L)))
                .containsOnly(entry(saved.id(), new ProductPersistencePort.ProductBrief(
                        "还没上架的立牌", "https://example.test/draft-cover.png")));
        assertThat(storage.findBriefs(List.of())).isEmpty();
        assertThat(storage.findBriefs(null)).isEmpty();
        assertThat(storage.isListed(saved.id())).isFalse();
        assertThat(storage.isListed(987_654_321L)).isFalse();
    }

    @Test
    void galleryAndAttributesSurviveTheRoundTripInTheGivenOrder() {
        Product draft = Product.draft(merchantId, listing("抱枕"),
                new ProductMedia(List.of("/b.jpg", "/a.jpg", "/c.jpg"),
                        List.of(new ProductMedia.ProductAttribute("材质", "仿超柔"),
                                new ProductMedia.ProductAttribute("尺寸", "100×150cm"))));
        draft.addSku(sku("默认", new BigDecimal("79.00"), null, 1));

        Product reloaded = storage.findById(storage.save(draft).id()).orElseThrow();

        // 顺序必须原样回来：sort_order 存的就是商户给的顺序，不是按 URL 或 id 排
        assertThat(reloaded.media().imageUrls()).containsExactly("/b.jpg", "/a.jpg", "/c.jpg");
        assertThat(reloaded.media().attributes())
                .extracting(ProductMedia.ProductAttribute::name)
                .containsExactly("材质", "尺寸");
    }

    @Test
    void reorderingTheGalleryDoesNotCollideWithTheUniqueOrderConstraint() {
        // 整体替换而不是逐行 diff，正是为了这一幕：把第 3 张挪到第 1 位，
        // 逐行改 sort_order 会在中途出现两行同号，撞 uk_product_image_order
        Product draft = Product.draft(merchantId, listing("立牌"),
                new ProductMedia(List.of("/1.jpg", "/2.jpg", "/3.jpg"), List.of()));
        draft.addSku(sku("默认", new BigDecimal("10.00"), null, 1));
        Product saved = storage.save(draft);

        saved.editByMerchant(listing("立牌"),
                new ProductMedia(List.of("/3.jpg", "/1.jpg"), List.of()), false);
        Product reloaded = storage.findById(storage.save(saved).id()).orElseThrow();

        assertThat(reloaded.media().imageUrls()).containsExactly("/3.jpg", "/1.jpg");
    }

    @Test
    void clearingTheGalleryRemovesTheRowsRatherThanLeavingOrphans() {
        Product draft = Product.draft(merchantId, listing("徽章"),
                new ProductMedia(List.of("/1.jpg"),
                        List.of(new ProductMedia.ProductAttribute("直径", "58mm"))));
        draft.addSku(sku("默认", new BigDecimal("20.00"), null, 1));
        Product saved = storage.save(draft);

        saved.editByMerchant(listing("徽章"), ProductMedia.empty(), false);
        storage.save(saved);

        assertThat(countRows("product_image", saved.id())).isZero();
        assertThat(countRows("product_attribute", saved.id())).isZero();
    }


    private static ProductListing listing(String title) {
        return new ProductListing(title, null, null, null, null);
    }

    private static ProductSku sku(String name, BigDecimal amount, Long points, Integer stock) {
        return ProductSku.create(null, name, new SkuPricing(amount, points, null), stock, 0, null);
    }

    @Test
    void persistsAndClearsProductShowcaseVideoUrl() {
        Product draft = Product.draft(
                merchantId,
                listing("带介绍视频的桌游"),
                new ProductMedia("/api/v1/media/5698/content", List.of("https://example.test/cover.png"), List.of()));
        draft.addSku(sku("首发装", new BigDecimal("128.00"), null, 15));
        Product saved = storage.save(draft);

        assertThat(saved.media().videoUrl()).isEqualTo("/api/v1/media/5698/content");
        assertThat(storage.findById(saved.id()).orElseThrow().media().videoUrl())
                .isEqualTo("/api/v1/media/5698/content");

        saved.editByMerchant(
                listing("带介绍视频的桌游"),
                new ProductMedia(null, List.of("https://example.test/cover.png"), List.of()),
                false);
        Product cleared = storage.save(saved);
        assertThat(cleared.media().videoUrl()).isNull();
        assertThat(storage.findById(saved.id()).orElseThrow().media().videoUrl()).isNull();
    }

    @SuppressWarnings("unchecked")
    private static <T> T transactional(T repository, PlatformTransactionManager transactions) {
        ProxyFactory proxy = new ProxyFactory(repository);
        proxy.addAdvice(new TransactionInterceptor(transactions, new AnnotationTransactionAttributeSource()));
        return (T) proxy.getProxy();
    }

    private long insertMerchant() {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO commerce.merchant (owner_user_id, display_name)"
                    + " VALUES (" + OWNER_ID + ", '商品测试商户') RETURNING id");
            try (ResultSet rs = statement.getResultSet()) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException(exception);
        }
    }

    /** 直接查库计数，绕开 JPA 一级缓存——否则删掉的行可能仍在会话里"存在"。 */
    private int countRows(String table, long productId) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT count(*) FROM commerce." + table + " WHERE product_id = " + productId)) {
            rs.next();
            return rs.getInt(1);
        } catch (SQLException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private String columnType(String table, String column) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT udt_name FROM information_schema.columns"
                             + " WHERE table_schema = 'commerce' AND table_name = '" + table + "'"
                             + " AND column_name = '" + column + "'")) {
            rs.next();
            return rs.getString(1);
        } catch (SQLException exception) {
            throw new IllegalStateException(exception);
        }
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
