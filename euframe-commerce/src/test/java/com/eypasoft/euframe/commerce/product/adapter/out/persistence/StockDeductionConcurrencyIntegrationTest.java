package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import com.eypasoft.euframe.commerce.product.application.port.out.PurchaseSku;

import com.eypasoft.euframe.commerce.product.application.port.out.StockPort;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductPersistencePort;
import com.eypasoft.euframe.commerce.product.application.ProductDiscountService;
import com.eypasoft.euframe.commerce.product.domain.ProductSku;
import com.eypasoft.euframe.commerce.product.domain.SkuPricing;
import com.eypasoft.euframe.commerce.domain.ProductStatus;
import com.eypasoft.euframe.commerce.merchant.application.MerchantDirectory;
import com.eypasoft.euframe.commerce.merchant.application.MerchantSalePolicy;
import com.eypasoft.euframe.commerce.merchant.application.MerchantShippingService;
import com.eypasoft.euframe.commerce.merchant.application.SpendDiscountService;
import com.eypasoft.euframe.commerce.merchant.domain.ShippingPolicy;
import com.eypasoft.euframe.commerce.order.application.CheckoutService;
import com.eypasoft.euframe.commerce.order.application.InMemoryOrders;
import com.eypasoft.euframe.commerce.order.application.OrderLifecycleService;
import com.eypasoft.euframe.commerce.order.application.OrderNotifier;
import com.eypasoft.euframe.commerce.order.application.port.out.CartPersistencePort;
import com.eypasoft.euframe.commerce.order.application.port.out.CashPaymentPort;
import com.eypasoft.euframe.commerce.order.application.port.out.ShippingAddressPersistencePort;
import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.order.domain.OrderTestFixtures;
import com.eypasoft.euframe.commerce.order.domain.ShippingAddress;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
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
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.Clock;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;

/**
 * 库存原子扣减在真实 PostgreSQL 上的并发语义。
 *
 * <p>单行 UPDATE 防止最后一件超卖；多行事务还需统一锁顺序，才能让相反顺序的购物车、
 * 结算与取消同时完成。库存和事务使用生产 JPA 适配器，报价目录及订单投影使用测试替身。</p>
 */
class StockDeductionConcurrencyIntegrationTest {

    private static final long OWNER_ID = 9971L;

    private EntityManagerFactory entityManagerFactory;
    private StockPort stock;
    private PlatformTransactionManager transactions;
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

        transactions = new JpaTransactionManager(entityManagerFactory);
        var sharedEm = SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory);
        JpaRepositoryFactory repositories = new JpaRepositoryFactory(sharedEm);
        stock = new JpaStockAdapter(
                transactional(repositories.getRepository(ProductSkuRepository.class), transactions));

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

    @Test
    void reversedCartsCanCheckoutConcurrentlyWithoutDeadlock() throws Exception {
        long first = insertSkuWithStock(10);
        long second = insertSkuWithStock(10);
        StockPort coordinated = coordinateFirstLocks(stock);
        runTogether(() -> checkout(coordinated, first, second), () -> checkout(coordinated, second, first));
        assertThat(readStock(first)).isEqualTo(8);
        assertThat(readStock(second)).isEqualTo(8);
    }

    @Test
    void checkoutAndCancellationOfAReverseOrderedLegacyOrderDoNotDeadlock() throws Exception {
        long first = insertSkuWithStock(10);
        long second = insertSkuWithStock(10);
        StockPort coordinated = coordinateFirstLocks(stock);
        runTogether(() -> checkout(coordinated, first, second), () -> cancel(coordinated, second, first));
        assertThat(readStock(first)).isEqualTo(10);
        assertThat(readStock(second)).isEqualTo(10);
    }

    @Test
    void staleSkuEditCannotOverwriteACommittedPurchase() {
        assertStaleEditRejected(false);
    }

    @Test
    void staleSkuEditCannotOverwriteACommittedRestock() {
        assertStaleEditRejected(true);
    }

    @Test
    void deductAllUpdatesMultipleFiniteAndUnlimitedSkusInOneQuery() {
        long skuA = insertSkuWithStock(10);
        long skuB = insertSkuWithStock(null);
        long skuC = insertSkuWithStock(5);

        // Pass unsorted order; adapter & SQL lock and update in ascending skuId order
        var deducted = stock.deductAll(List.of(
                new StockPort.StockDeduction(skuC, 2),
                new StockPort.StockDeduction(skuB, 99),
                new StockPort.StockDeduction(skuA, 4)), Instant.now());

        assertThat(deducted).containsExactlyInAnyOrder(skuA, skuB, skuC);
        assertThat(readStock(skuA)).isEqualTo(6);
        assertThat(readStock(skuB)).isNull();
        assertThat(readStock(skuC)).isEqualTo(3);
    }

    @Test
    void staleSkuEditCannotOverwriteACommittedBatchDeduction() {
        long skuId = insertSkuWithStock(5);
        var entityManager = SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory);
        try (var executor = Executors.newSingleThreadExecutor()) {
            Throwable failure = catchThrowable(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
                var editing = entityManager.find(ProductSkuEntity.class, skuId);
                try {
                    executor.submit(() -> assertThat(stock.deductAll(
                            List.of(new StockPort.StockDeduction(skuId, 2)), Instant.now()))
                            .containsExactly(skuId)).get(10, TimeUnit.SECONDS);
                } catch (Exception concurrentFailure) {
                    throw new IllegalStateException("Concurrent batch deduction failed", concurrentFailure);
                }
                editing.setDisplayName("Edited after batch deduction");
            }));
            assertThat(readStock(skuId)).isEqualTo(3);
            assertThat(failure).isInstanceOf(org.springframework.dao.OptimisticLockingFailureException.class);
        }
    }

    @Test
    void partialStockFailureInBatchCheckoutRollsBackAllStockChangesWith409() {
        long skuA = insertSkuWithStock(10);
        long skuB = insertSkuWithStock(1);

        var products = mock(ProductPersistencePort.class);
        var purchaseSkus = new java.util.HashMap<Long, PurchaseSku>();
        // Snapshot still reports 10 for both SKUs so requireCanBuy passes and deductAll catches the shortage
        purchaseSkus.put(skuA, new PurchaseSku(skuA, merchantId, ProductStatus.LISTED, "充足商品", null, null,
                ProductSku.rehydrate(skuA, null, "Standard", new SkuPricing(BigDecimal.ONE, null, null), 10, 0, true, null)));
        purchaseSkus.put(skuB, new PurchaseSku(skuB, merchantId, ProductStatus.LISTED, "缺货商品", null, null,
                ProductSku.rehydrate(skuB, null, "Standard", new SkuPricing(BigDecimal.ONE, null, null), 10, 0, true, null)));
        when(products.findPurchaseSkus(any())).thenReturn(purchaseSkus);
        var addresses = mock(ShippingAddressPersistencePort.class);
        when(addresses.findDefaultOf(21L))
                .thenReturn(Optional.of(ShippingAddress.create(21L, OrderTestFixtures.consignee(), true)));
        var settings = mock(RuntimeSettingsProvider.class);
        when(settings.mallEnabled()).thenReturn(true);
        var shipping = mock(MerchantShippingService.class);
        when(shipping.policiesOf(any()))
                .thenReturn(Map.of(merchantId, new ShippingPolicy(BigDecimal.ZERO, 0L, null, null)));
        var service = new CheckoutService(mock(CartPersistencePort.class), new InMemoryOrders(Clock.systemUTC()), products,
                stock, mock(MerchantSalePolicy.class), shipping,
                mock(SpendDiscountService.class), mock(ProductDiscountService.class), addresses, settings);

        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(status ->
                service.checkout(21L,
                        List.of(new CheckoutService.Item(skuA, 3), new CheckoutService.Item(skuB, 2)),
                        null, null, "batch-rollback-probe", null)))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(409);
                    assertThat(e.getMessageKey()).isEqualTo("commerce.order.stock_insufficient");
                    assertThat(e.getMessage()).isEqualTo("「缺货商品」库存不足");
                });

        // Transaction rolled back: skuA must NOT have been deducted
        assertThat(readStock(skuA)).isEqualTo(10);
        assertThat(readStock(skuB)).isEqualTo(1);
    }

    @Test
    void reversedBatchDeductionsCompleteConcurrentlyWithoutDeadlock() throws Exception {
        long first = insertSkuWithStock(20);
        long second = insertSkuWithStock(20);
        runTogether(
                () -> assertThat(stock.deductAll(List.of(
                        new StockPort.StockDeduction(first, 3),
                        new StockPort.StockDeduction(second, 2)), Instant.now()))
                        .containsExactlyInAnyOrder(first, second),
                () -> assertThat(stock.deductAll(List.of(
                        new StockPort.StockDeduction(second, 4),
                        new StockPort.StockDeduction(first, 5)), Instant.now()))
                        .containsExactlyInAnyOrder(first, second));
        assertThat(readStock(first)).isEqualTo(12);
        assertThat(readStock(second)).isEqualTo(14);
    }

    @Test
    void restoreAllUpdatesMultipleFiniteAndUnlimitedSkusInOneQuery() {
        long skuA = insertSkuWithStock(6);
        long skuB = insertSkuWithStock(null);
        long skuC = insertSkuWithStock(3);
        long versionA = readVersion(skuA);
        long versionB = readVersion(skuB);
        long versionC = readVersion(skuC);
        Instant restoreAt = Instant.parse("2026-10-01T12:34:56Z");

        stock.restoreAll(List.of(
                new StockPort.StockDeduction(skuC, 2),
                new StockPort.StockDeduction(skuB, 5),
                new StockPort.StockDeduction(skuA, 4)), restoreAt);

        assertThat(readStock(skuA)).isEqualTo(10);
        assertThat(readStock(skuB)).isNull();
        assertThat(readStock(skuC)).isEqualTo(5);
        assertThat(readVersion(skuA)).isEqualTo(versionA + 1);
        assertThat(readVersion(skuB)).isEqualTo(versionB + 1);
        assertThat(readVersion(skuC)).isEqualTo(versionC + 1);
        assertThat(readUpdatedAt(skuA)).isEqualTo(restoreAt);
        assertThat(readUpdatedAt(skuB)).isEqualTo(restoreAt);
        assertThat(readUpdatedAt(skuC)).isEqualTo(restoreAt);
    }

    @Test
    void restoreAllAggregatesDuplicateSkuQuantitiesSafely() {
        long skuA = insertSkuWithStock(5);
        long skuB = insertSkuWithStock(10);
        long versionA = readVersion(skuA);
        long versionB = readVersion(skuB);

        stock.restoreAll(List.of(
                new StockPort.StockDeduction(skuB, 1),
                new StockPort.StockDeduction(skuA, 2),
                new StockPort.StockDeduction(skuA, 3)), Instant.now());

        assertThat(readStock(skuA)).isEqualTo(10);
        assertThat(readStock(skuB)).isEqualTo(11);
        assertThat(readVersion(skuA)).isEqualTo(versionA + 1);
        assertThat(readVersion(skuB)).isEqualTo(versionB + 1);
    }

    @Test
    void restoreAllWithEmptyOrNullListIsANoOp() {
        long skuId = insertSkuWithStock(5);
        long version = readVersion(skuId);

        stock.restoreAll(List.of(), Instant.now());
        stock.restoreAll(null, Instant.now());

        assertThat(readStock(skuId)).isEqualTo(5);
        assertThat(readVersion(skuId)).isEqualTo(version);
    }

    @Test
    void staleSkuEditCannotOverwriteACommittedBatchRestoration() {
        long skuId = insertSkuWithStock(5);
        var entityManager = SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory);
        try (var executor = Executors.newSingleThreadExecutor()) {
            Throwable failure = catchThrowable(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
                var editing = entityManager.find(ProductSkuEntity.class, skuId);
                try {
                    executor.submit(() -> stock.restoreAll(
                            List.of(new StockPort.StockDeduction(skuId, 2)), Instant.now()))
                            .get(10, TimeUnit.SECONDS);
                } catch (Exception concurrentFailure) {
                    throw new IllegalStateException("Concurrent batch restoration failed", concurrentFailure);
                }
                editing.setDisplayName("Edited after batch restoration");
            }));
            assertThat(readStock(skuId)).isEqualTo(7);
            assertThat(failure).isInstanceOf(org.springframework.dao.OptimisticLockingFailureException.class);
        }
    }

    @Test
    void reversedBatchRestorationsCompleteConcurrentlyWithoutDeadlock() throws Exception {
        long first = insertSkuWithStock(10);
        long second = insertSkuWithStock(10);
        runTogether(
                () -> stock.restoreAll(List.of(
                        new StockPort.StockDeduction(first, 3),
                        new StockPort.StockDeduction(second, 2)), Instant.now()),
                () -> stock.restoreAll(List.of(
                        new StockPort.StockDeduction(second, 4),
                        new StockPort.StockDeduction(first, 5)), Instant.now()));
        assertThat(readStock(first)).isEqualTo(18);
        assertThat(readStock(second)).isEqualTo(16);
    }

    private void assertStaleEditRejected(boolean restock) {
        long skuId = insertSkuWithStock(5);
        var entityManager = SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory);
        try (var executor = Executors.newSingleThreadExecutor()) {
            Throwable failure = catchThrowable(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
                var editing = entityManager.find(ProductSkuEntity.class, skuId);
                try {
                    executor.submit(() -> {
                        if (restock) stock.restore(skuId, 2, Instant.now());
                        else assertThat(stock.deduct(skuId, 2, Instant.now())).isTrue();
                    }).get(10, TimeUnit.SECONDS);
                } catch (Exception concurrentFailure) {
                    throw new IllegalStateException("Concurrent inventory update failed", concurrentFailure);
                }
                editing.setDisplayName("Edited after inventory changed");
            }));
            assertThat(readStock(skuId)).isEqualTo(restock ? 7 : 3);
            assertThat(failure).isInstanceOf(org.springframework.dao.OptimisticLockingFailureException.class);
        }
    }

    private void checkout(StockPort inventory, long first, long second) {
        var products = mock(ProductPersistencePort.class);
        var purchaseSkus = new java.util.HashMap<Long, PurchaseSku>();
        for (long skuId : List.of(first, second)) {
            var sku = ProductSku.rehydrate(skuId, null, "Standard", new SkuPricing(BigDecimal.ONE, null, null), 10, 0, true, null);
            purchaseSkus.put(skuId, new PurchaseSku(
                    skuId, merchantId, ProductStatus.LISTED, "Stock probe", null, null, sku));
        }
        when(products.findPurchaseSkus(any())).thenReturn(purchaseSkus);
        var addresses = mock(ShippingAddressPersistencePort.class);
        when(addresses.findDefaultOf(21L)).thenReturn(Optional.of(ShippingAddress.create(21L, OrderTestFixtures.consignee(), true)));
        var settings = mock(RuntimeSettingsProvider.class);
        when(settings.mallEnabled()).thenReturn(true);
        var shipping = mock(MerchantShippingService.class);
        when(shipping.policiesOf(any())).thenReturn(Map.of(merchantId, new ShippingPolicy(BigDecimal.ZERO, 0L, null, null)));
        var service = new CheckoutService(mock(CartPersistencePort.class), new InMemoryOrders(Clock.systemUTC()), products,
                inventory, mock(MerchantSalePolicy.class), shipping,
                mock(SpendDiscountService.class), mock(ProductDiscountService.class), addresses, settings);
        var created = service.checkout(21L, List.of(new CheckoutService.Item(first, 1), new CheckoutService.Item(second, 1)),
                null, null, "stock-order-probe", null);
        // Lock ordering must not reorder the buyer's line snapshots.
        assertThat(created.getFirst().lines()).extracting(line -> line.skuId()).containsExactly(first, second);
    }

    private void cancel(StockPort inventory, long first, long second) {
        var orders = new InMemoryOrders(Clock.systemUTC());
        var lines = List.of(first, second).stream()
                .map(id -> OrderLine.of(id, id, "Stock probe", "Standard", BigDecimal.ONE, null, 1)).toList();
        var order = orders.save(OrderTestFixtures.pendingOrder("stock-cancel-probe", 21L, merchantId, lines, null, Instant.now()));
        var cash = mock(CashPaymentPort.class);
        when(cash.confirmUnpaid(order.id())).thenReturn(true);
        var service = new OrderLifecycleService(orders, inventory, cash, mock(MerchantDirectory.class),
                mock(OrderNotifier.class), transactions);
        service.cancelByBuyer(21L, order.id());
    }

    private void runTogether(Runnable first, Runnable second) throws Exception {
        try (var executor = Executors.newFixedThreadPool(2)) {
            var attempts = List.of(first, second).stream().map(action -> executor.submit(() ->
                    new TransactionTemplate(transactions).executeWithoutResult(status -> action.run()))).toList();
            for (var attempt : attempts) attempt.get(15, TimeUnit.SECONDS);
        }
    }

    /** Align competing transactions after their first distinct lock; identical first locks serialize naturally. */
    private static StockPort coordinateFirstLocks(StockPort delegate) {
        var firstKeys = new ConcurrentHashMap<Thread, Long>();
        var entered = new CyclicBarrier(2);
        var acquired = new CyclicBarrier(2);
        return new StockPort() {
            private void change(long id, Runnable write) {
                boolean first = firstKeys.putIfAbsent(Thread.currentThread(), id) == null;
                if (first) await(entered);
                write.run();
                if (first && firstKeys.values().stream().distinct().count() == 2) await(acquired);
            }

            @Override
            public boolean deduct(long id, int quantity, Instant now) {
                change(id, () -> assertThat(delegate.deduct(id, quantity, now)).isTrue());
                return true;
            }

            @Override
            public void restore(long id, int quantity, Instant now) {
                change(id, () -> delegate.restore(id, quantity, now));
            }
        };
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await(10, TimeUnit.SECONDS);
        } catch (Exception failure) {
            throw new IllegalStateException("Stock race synchronization failed", failure);
        }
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

    private long readVersion(long skuId) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT version FROM commerce.product_sku WHERE id = " + skuId)) {
            rs.next();
            return rs.getLong(1);
        } catch (SQLException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private Instant readUpdatedAt(long skuId) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT updated_at FROM commerce.product_sku WHERE id = " + skuId)) {
            rs.next();
            return rs.getTimestamp(1).toInstant();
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
