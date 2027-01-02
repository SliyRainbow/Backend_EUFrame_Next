package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import com.eypasoft.euframe.commerce.product.application.port.out.ProductDiscountPersistencePort;
import com.eypasoft.euframe.commerce.product.domain.ProductDiscount;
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

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 限时折扣在真实 PostgreSQL 上的持久化语义：一件商品一个、整份替换、按时间窗一次查齐，
 * 折扣范围与时长的 CHECK，以及商品删掉时折扣随之清掉。
 */
class ProductDiscountPersistenceIntegrationTest {

    private static final long OWNER_ID = 9991L;
    private static final Instant NOW = Instant.parse("2026-10-20T08:00:00Z");
    private static final BigDecimal RATE = new BigDecimal("0.80");

    private EntityManagerFactory entityManagerFactory;
    private ProductDiscountPersistencePort sales;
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
        ProductDiscountRepository repository = new JpaRepositoryFactory(sharedEm)
                .getRepository(ProductDiscountRepository.class);
        ProxyFactory proxy = new ProxyFactory(repository);
        proxy.addAdvice(new TransactionInterceptor(transactions, new AnnotationTransactionAttributeSource()));
        sales = new JpaProductDiscountStorageAdapter((ProductDiscountRepository) proxy.getProxy(),
                Clock.fixed(NOW, ZoneOffset.UTC));

        executeSql("INSERT INTO identity.user_account (id, password, role, status, created_at, updated_at, username,"
                + " version, token_version) VALUES (" + OWNER_ID + ", 'x', 'USER', 1, now(), now(), 'flash_probe_"
                + OWNER_ID + "', 0, 1)");
        merchantId = queryLong("INSERT INTO commerce.merchant (owner_user_id, display_name)"
                + " VALUES (" + OWNER_ID + ", '限时折扣测试商户') RETURNING id");
    }

    @AfterEach
    void tearDown() {
        // 折扣随商品级联删除
        executeSql("DELETE FROM commerce.product WHERE merchant_id = " + merchantId);
        executeSql("DELETE FROM commerce.merchant WHERE id = " + merchantId);
        executeSql("DELETE FROM identity.user_account WHERE id = " + OWNER_ID);
        entityManagerFactory.close();
    }

    @Test
    void aSaleRoundTripsAndIsReplacedAsAWhole() {
        long productId = insertProduct("亚克力立牌");
        ProductDiscount first = new ProductDiscount(productId, null, RATE, NOW, NOW.plus(Duration.ofDays(2)));
        sales.save(first);
        assertThat(sales.findByProduct(productId)).contains(first);

        ProductDiscount second = new ProductDiscount(productId, null, new BigDecimal("0.5"), NOW.plusSeconds(60),
                NOW.plusSeconds(60).plus(ProductDiscount.MAX_DURATION));
        sales.save(second);
        assertThat(sales.findByProduct(productId)).contains(second);
        assertThat(queryLong("SELECT count(*) FROM commerce.product_discount WHERE product_id = " + productId))
                .isEqualTo(1L);

        sales.deleteByProduct(productId);
        assertThat(sales.findByProduct(productId)).isEmpty();
    }

    @Test
    void onlySalesRunningAtTheGivenMomentAreFound() {
        long running = insertProduct("进行中的");
        long upcoming = insertProduct("还没开始的");
        long ended = insertProduct("刚刚结束的");
        long plain = insertProduct("没有折扣的");
        long ongoing = insertProduct("长期活动");
        long scheduled = insertProduct("尚未开始的长期活动");
        sales.save(new ProductDiscount(ongoing, "消费立减", RATE, NOW.minus(Duration.ofDays(366)), null));
        sales.save(new ProductDiscount(scheduled, "消费立减", RATE, NOW.plusSeconds(60), null));
        sales.save(new ProductDiscount(running, null, RATE, NOW.minusSeconds(60), NOW.plusSeconds(60)));
        sales.save(new ProductDiscount(upcoming, null, RATE, NOW.plusSeconds(60), NOW.plusSeconds(120)));
        // [开始, 结束)：结束那一刻起就不算了
        sales.save(new ProductDiscount(ended, null, RATE, NOW.minusSeconds(120), NOW));

        assertThat(sales.findActiveByProducts(List.of(running, upcoming, ended, plain, ongoing, scheduled), NOW))
                .containsOnlyKeys(running, ongoing);
        assertThat(sales.findByProduct(ongoing)).get().satisfies(discount -> {
            assertThat(discount.name()).isEqualTo("消费立减");
            assertThat(discount.endsAt()).isNull();
        });
        assertThat(sales.findActiveByProducts(List.of(), NOW)).isEmpty();
    }

    @Test
    void theDatabaseRefusesRatesAndWindowsOutsideTheRules() {
        long productId = insertProduct("亚克力立牌");
        String insert = "INSERT INTO commerce.product_discount (product_id, discount_rate, starts_at, ends_at)"
                + " VALUES (" + productId + ", %s)";
        assertThatThrownBy(() -> executeSql(insert.formatted("0.05, now(), now() + interval '1 day'")))
                .hasMessageContaining("ck_product_discount_rate");
        assertThatThrownBy(() -> executeSql(insert.formatted("1.00, now(), now() + interval '1 day'")))
                .hasMessageContaining("ck_product_discount_rate");
        assertThatThrownBy(() -> executeSql(insert.formatted("0.80, now(), now()")))
                .hasMessageContaining("ck_product_discount_window");
        assertThatThrownBy(() -> executeSql(insert.formatted("0.80, now(), now() + interval '32 days'")))
                .hasMessageContaining("ck_product_discount_window");
    }

    @Test
    void promotedProductsExcludeUnavailableStockHiddenListingsAndInactiveShopsBeforeApplyingTheLimit() {
        long available = insertProduct("活动商品");
        long later = insertProduct("稍晚开始");
        long empty = insertProduct("无库存");
        long disabled = insertProduct("停用规格");
        long draft = insertProduct("草稿");
        long upcoming = insertProduct("待开始");
        long ended = insertProduct("已结束");
        for (long id : List.of(available, later, empty, disabled, draft, upcoming, ended)) {
            executeSql("INSERT INTO commerce.product_sku(product_id,display_name,price_points,stock_quantity) VALUES (" + id + ",'默认',100,5)");
            sales.save(new ProductDiscount(id, "活动", RATE, NOW.minusSeconds(60), null));
        }
        sales.save(new ProductDiscount(later, "活动", RATE, NOW.minusSeconds(30), null));
        sales.save(new ProductDiscount(upcoming, "活动", RATE, NOW.plusSeconds(60), null));
        sales.save(new ProductDiscount(ended, "活动", RATE, NOW.minusSeconds(60), NOW));
        executeSql("UPDATE commerce.product_sku SET stock_quantity=0 WHERE product_id=" + empty);
        executeSql("UPDATE commerce.product_sku SET is_active=false WHERE product_id=" + disabled);
        executeSql("UPDATE commerce.product SET status='DRAFT' WHERE id=" + draft);
        assertThat(sales.findPromoted(NOW, 3)).extracting(ProductDiscount::productId).containsExactly(later, available);
        assertThat(sales.findPromoted(NOW, 1)).extracting(ProductDiscount::productId).containsExactly(later);
        executeSql("UPDATE commerce.merchant SET status='SUSPENDED' WHERE id=" + merchantId);
        assertThat(sales.findPromoted(NOW, 3)).isEmpty();
    }

    @Test
    void promotedProductsOrderByStartsAtDescThenProductIdDescAndUseCoveringIndexWithoutSort() {
        List<Long> productIds = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            long id = insertProduct("活动商品-" + i);
            productIds.add(id);
            executeSql("INSERT INTO commerce.product_sku(product_id,display_name,price_points,stock_quantity)"
                    + " VALUES (" + id + ",'默认',100,5)");
            // 最后两件共享最新的 starts_at，以验证按 product_id DESC 决胜；其余按 starts_at 递增分布
            Instant startsAt = i >= 198 ? NOW.minusSeconds(10) : NOW.minusSeconds(300L - i);
            Instant endsAt = i % 2 == 0 ? NOW.plusSeconds(3600) : null;
            sales.save(new ProductDiscount(id, "活动", RATE, startsAt, endsAt));
        }

        // 同 starts_at 按 product_id DESC 决胜，其次按 starts_at DESC
        long tiedHigherId = productIds.get(199);
        long tiedLowerId = productIds.get(198);
        long thirdId = productIds.get(197);
        assertThat(sales.findPromoted(NOW, 3))
                .extracting(ProductDiscount::productId)
                .containsExactly(tiedHigherId, tiedLowerId, thirdId);

        executeSql("VACUUM ANALYZE commerce.product_discount");
        executeSql("VACUUM ANALYZE commerce.product");
        executeSql("VACUUM ANALYZE commerce.product_sku");
        executeSql("VACUUM ANALYZE commerce.merchant");

        String plan = explainSql("""
                SELECT d.product_id, d.discount_rate, d.ends_at, d.name, d.starts_at, d.updated_at, d.version
                FROM commerce.product_discount d
                JOIN commerce.product p ON p.id = d.product_id
                WHERE p.status = 'LISTED'
                  AND d.starts_at <= TIMESTAMPTZ '2026-10-20T08:00:00Z'
                  AND (d.ends_at IS NULL OR d.ends_at > TIMESTAMPTZ '2026-10-20T08:00:00Z')
                  AND EXISTS (SELECT 1 FROM commerce.merchant m WHERE m.id = p.merchant_id AND m.status = 'ACTIVE')
                  AND EXISTS (SELECT 1 FROM commerce.product_sku s WHERE s.product_id = p.id AND s.is_active = true
                              AND (s.stock_quantity IS NULL OR s.stock_quantity > 0))
                ORDER BY d.starts_at DESC, d.product_id DESC
                FETCH FIRST 3 ROWS ONLY
                """);

        assertThat(plan)
                .as("findPromoted EXPLAIN (ANALYZE, BUFFERS) should use idx_product_discount_active_window without Sort:\n%s",
                        plan)
                .contains("idx_product_discount_active_window")
                .doesNotContain("Sort  ");
    }

    @Test
    void deletingTheProductTakesItsSaleWithIt() {
        long productId = insertProduct("亚克力立牌");
        sales.save(new ProductDiscount(productId, null, RATE, NOW, NOW.plusSeconds(60)));

        executeSql("DELETE FROM commerce.product WHERE id = " + productId);

        assertThat(queryLong("SELECT count(*) FROM commerce.product_discount WHERE product_id = " + productId))
                .isZero();
    }

    private long insertProduct(String title) {
        return queryLong("INSERT INTO commerce.product (merchant_id, title, status, listed_at)"
                + " VALUES (" + merchantId + ", '" + title + "', 'LISTED', now()) RETURNING id");
    }

    private static long queryLong(String sql) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
            try (ResultSet rs = statement.getResultSet()) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException(exception.getMessage(), exception);
        }
    }

    private static String explainSql(String sql) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("EXPLAIN (ANALYZE, BUFFERS) " + sql)) {
            StringBuilder plan = new StringBuilder();
            while (rs.next()) {
                plan.append(rs.getString(1)).append('\n');
            }
            return plan.toString();
        } catch (SQLException exception) {
            throw new IllegalStateException(exception.getMessage(), exception);
        }
    }

    private static void executeSql(String sql) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (SQLException exception) {
            throw new IllegalStateException(exception.getMessage(), exception);
        }
    }
}
