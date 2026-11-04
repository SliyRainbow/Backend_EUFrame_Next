package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import com.eypasoft.euframe.commerce.product.application.port.out.StockPort;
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
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 库存原子扣减在真实 PostgreSQL 上的并发语义。
 *
 * <p>要证的事只有一件：两个买家同时抢最后一件，只有一个能抢到——
 * 不超卖由那条原子 UPDATE（{@code stock >= :qty 才扣}）保证，而不是应用层的先查后写。
 * 内存库/串行测试证不了这件事，必须真库 + 真并发。</p>
 */
class StockDeductionConcurrencyIntegrationTest {

    private static final long OWNER_ID = 9971L;

    private EntityManagerFactory entityManagerFactory;
    private StockPort stock;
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
        stock = new JpaStockAdapter(
                transactional(repositories.getRepository(ProductSkuRepository.class), transactions),
                java.time.Clock.systemUTC());

        executeSql("INSERT INTO identity.user_account (id, password, role, status, created_at,"
                + " updated_at, username, version, token_version)"
                + " VALUES (" + OWNER_ID + ", 'x', 'USER', 1, now(), now(), 'stock_probe_" + OWNER_ID + "', 0, 1)");
        merchantId = insertMerchant();
    }

    @AfterEach
    void tearDown() {
        executeSql("DELETE FROM commerce.product_sku WHERE product_id IN"
                + " (SELECT id FROM commerce.product WHERE merchant_id = " + merchantId + ")");
        executeSql("DELETE FROM commerce.product WHERE merchant_id = " + merchantId);
        executeSql("DELETE FROM commerce.merchant WHERE owner_user_id = " + OWNER_ID);
        executeSql("DELETE FROM identity.user_account WHERE id = " + OWNER_ID);
        entityManagerFactory.close();
    }

    @Test
    void twoBuyersRacingForTheLastItemCannotBothWin() throws Exception {
        long skuId = insertSkuWithStock(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        try {
            // 两个线程对齐起跑：尽量让两条 UPDATE 真正并发
            List<Future<Boolean>> attempts = java.util.stream.IntStream.range(0, 2)
                    .mapToObj(i -> pool.submit(() -> {
                        ready.countDown();
                        go.await();
                        return stock.deduct(skuId, 1, Instant.now());
                    }))
                    .toList();
            ready.await();
            go.countDown();

            int succeeded = 0;
            for (Future<Boolean> attempt : attempts) {
                if (attempt.get()) succeeded++;
            }

            assertThat(succeeded).isEqualTo(1);
            assertThat(readStock(skuId)).isEqualTo(0);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void unlimitedStockNeverRunsOut() {
        long skuId = insertSkuWithStock(null);

        assertThat(stock.deduct(skuId, 999, Instant.now())).isTrue();
        // 不限量的规格扣完还是 NULL，不是某个大数
        assertThat(readStock(skuId)).isNull();
    }

    @Test
    void restoringPutsTheStockBack() {
        long skuId = insertSkuWithStock(5);
        stock.deduct(skuId, 3, Instant.now());

        stock.restore(skuId, 3, Instant.now());

        assertThat(readStock(skuId)).isEqualTo(5);
    }

    private long insertMerchant() {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO commerce.merchant (owner_user_id, display_name)"
                    + " VALUES (" + OWNER_ID + ", '库存测试商户') RETURNING id");
            try (ResultSet rs = statement.getResultSet()) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private long insertSkuWithStock(Integer stockQuantity) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO commerce.product (merchant_id, title, status)"
                    + " VALUES (" + merchantId + ", '库存测试商品', 'DRAFT') RETURNING id");
            long productId;
            try (ResultSet rs = statement.getResultSet()) {
                rs.next();
                productId = rs.getLong(1);
            }
            statement.execute("INSERT INTO commerce.product_sku (product_id, display_name, price_amount,"
                    + " stock_quantity) VALUES (" + productId + ", '标准款', 39.90, "
                    + (stockQuantity == null ? "NULL" : stockQuantity) + ") RETURNING id");
            try (ResultSet rs = statement.getResultSet()) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private Integer readStock(long skuId) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT stock_quantity FROM commerce.product_sku WHERE id = " + skuId)) {
            rs.next();
            return (Integer) rs.getObject(1);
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
