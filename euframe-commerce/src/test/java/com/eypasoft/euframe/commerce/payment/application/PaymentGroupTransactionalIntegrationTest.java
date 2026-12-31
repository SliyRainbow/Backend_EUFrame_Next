package com.eypasoft.euframe.commerce.payment.application;

import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.merchant.application.MerchantStorageStub;
import com.eypasoft.euframe.commerce.order.adapter.out.persistence.ShopOrderEntity;
import com.eypasoft.euframe.commerce.order.application.InMemoryStock;
import com.eypasoft.euframe.commerce.order.application.OrderLifecycleService;
import com.eypasoft.euframe.commerce.order.application.RecordingOrderNotifications;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort;
import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.order.domain.OrderTestFixtures;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.commerce.payment.adapter.out.persistence.PaymentAttemptEntity;
import com.eypasoft.euframe.commerce.payment.application.port.out.PaymentAttemptPersistencePort;
import com.eypasoft.euframe.commerce.payment.application.port.out.PaymentGroupPersistencePort;
import com.eypasoft.euframe.commerce.payment.domain.EpaySigner;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttempt;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttemptStatus;
import com.eypasoft.euframe.commerce.payment.domain.PaymentGroup;
import com.eypasoft.euframe.commerce.payment.domain.PaymentGroupStatus;
import com.eypasoft.euframe.common.model.OnlinePaymentChannel;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider.EpaySettings;
import com.eypasoft.euframe.testsupport.PaymentTestKeys;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.eypasoft.euframe.user.api.WalletPayment;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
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
import java.lang.reflect.Constructor;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Transactional PostgreSQL integration tests for combined cash payment groups:
 * multi-order callback settlement, duplicate callback idempotency, partial order cancellation
 * before payment, and amount mismatch rejection.
 */
class PaymentGroupTransactionalIntegrationTest {

    private static final long BUYER_ID = 9991L;
    private static final long OWNER_A_ID = 9992L;
    private static final long OWNER_B_ID = 9993L;
    private static final Instant FIXED_NOW = Instant.parse("2026-10-02T10:00:00Z");
    private static final String TRADE_NO = FakeEpayClient.TRADE_NO;
    private static final EpaySettings CONFIGURED = new EpaySettings(
            true, "https://pay.example.com/", "1001",
            PaymentTestKeys.MERCHANT_PRIVATE, PaymentTestKeys.PLATFORM_PUBLIC, true, true);

    private EntityManagerFactory entityManagerFactory;
    private OrderPersistencePort orders;
    private PaymentAttemptPersistencePort attempts;
    private PaymentGroupPersistencePort paymentGroups;
    private PaymentService paymentService;
    private OrderLifecycleService lifecycleService;
    private FakeEpayClient epayClient;
    private long merchantAId;
    private long merchantBId;
    private long productAId;
    private long productBId;

    @BeforeEach
    void setUp() throws Exception {
        DataSource source = PostgresIntegrationDatabase.dataSource();
        LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(source);
        factory.setPackagesToScan(
                ShopOrderEntity.class.getPackageName(),
                PaymentAttemptEntity.class.getPackageName());
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.setJpaPropertyMap(Map.of("hibernate.generate_statistics", "true"));
        factory.afterPropertiesSet();
        entityManagerFactory = factory.getObject();

        PlatformTransactionManager txManager = new JpaTransactionManager(entityManagerFactory);
        TransactionTemplate txTemplate = new TransactionTemplate(txManager);
        var sharedEm = SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory);
        JpaRepositoryFactory repos = new JpaRepositoryFactory(sharedEm);

        orders = createOrderAdapter(repos, txManager);
        attempts = createAttemptAdapter(repos, txManager);
        paymentGroups = createPaymentGroupAdapter(repos, txManager);

        for (long id : new long[]{BUYER_ID, OWNER_A_ID, OWNER_B_ID}) {
            executeSql("INSERT INTO identity.user_account (id, password, role, status, created_at,"
                    + " updated_at, username, version, token_version)"
                    + " VALUES (" + id + ", 'x', 'USER', 1, now(), now(), 'pg_probe_" + id + "', 0, 1)");
        }
        merchantAId = insertAndReturnId("INSERT INTO commerce.merchant (owner_user_id, display_name)"
                + " VALUES (" + OWNER_A_ID + ", '合并支付店铺A') RETURNING id");
        merchantBId = insertAndReturnId("INSERT INTO commerce.merchant (owner_user_id, display_name)"
                + " VALUES (" + OWNER_B_ID + ", '合并支付店铺B') RETURNING id");
        productAId = insertAndReturnId("INSERT INTO commerce.product (merchant_id, title)"
                + " VALUES (" + merchantAId + ", '立牌A') RETURNING id");
        productBId = insertAndReturnId("INSERT INTO commerce.product (merchant_id, title)"
                + " VALUES (" + merchantBId + ", '立牌B') RETURNING id");

        Clock clock = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
        epayClient = new FakeEpayClient();
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        when(settings.epay()).thenReturn(CONFIGURED);
        when(settings.siteUrl()).thenReturn("https://example.com");
        MerchantStorageStub merchants = new MerchantStorageStub(merchantAId, OWNER_A_ID);
        RecordingOrderNotifications notifications = new RecordingOrderNotifications();
        WalletRechargeService rechargeService = new WalletRechargeService(
                new InMemoryWalletRecharges(), epayClient, mock(WalletPayment.class), settings, txTemplate, clock);
        CashPaymentSettlement settlement = new CashPaymentSettlement(
                orders, attempts, paymentGroups, epayClient, settings,
                notifications.notifier(merchants), txTemplate, clock);
        paymentService = new PaymentService(
                orders, attempts, paymentGroups, settlement, settings, merchants.directory(),
                rechargeService, txTemplate, clock);
        lifecycleService = new OrderLifecycleService(
                orders, new InMemoryStock(), settlement, merchants.directory(),
                notifications.notifier(merchants), txManager);
    }

    @AfterEach
    void tearDown() {
        executeSql("DELETE FROM commerce.payment_group WHERE buyer_user_id = " + BUYER_ID);
        executeSql("DELETE FROM commerce.shop_order WHERE buyer_user_id = " + BUYER_ID);
        executeSql("DELETE FROM commerce.product WHERE id IN (" + productAId + ", " + productBId + ")");
        executeSql("DELETE FROM commerce.merchant WHERE owner_user_id IN (" + OWNER_A_ID + ", " + OWNER_B_ID + ")");
        executeSql("DELETE FROM identity.user_account WHERE id IN (" + BUYER_ID + ", " + OWNER_A_ID + ", " + OWNER_B_ID + ")");
        entityManagerFactory.close();
    }

    @Test
    void multiOrderCallbackSettlementAndDuplicateIdempotencyInPostgres() {
        ShopOrder orderA = savePendingCashOrder("202610020001", merchantAId, productAId, "39.90");
        ShopOrder orderB = savePendingCashOrder("202610020002", merchantBId, productBId, "50.10");

        var batch = paymentService.initiateBatchCash(
                BUYER_ID, List.of(orderA.id(), orderB.id()), OnlinePaymentChannel.ALIPAY, null);
        assertThat(batch.totalAmount()).isEqualByComparingTo("90.00");

        Map<String, String> notify = signedNotify(batch.outTradeNo(), "90.00", TRADE_NO, "TRADE_SUCCESS");
        assertThat(paymentService.handleNotify(notify)).isEqualTo("success");

        PaymentGroup settledGroup = paymentGroups.findById(batch.groupId()).orElseThrow();
        assertThat(settledGroup.status()).isEqualTo(PaymentGroupStatus.PAID);
        assertThat(settledGroup.channelTradeNo()).isEqualTo(TRADE_NO);
        assertThat(settledGroup.paidAt()).isEqualTo(FIXED_NOW);

        ShopOrder reloadedA = orders.findById(orderA.id()).orElseThrow();
        ShopOrder reloadedB = orders.findById(orderB.id()).orElseThrow();
        assertThat(reloadedA.status()).isEqualTo(OrderStatus.PAID);
        assertThat(reloadedA.paymentMethod()).isEqualTo(PaymentMethod.CASH);
        assertThat(reloadedB.status()).isEqualTo(OrderStatus.PAID);
        assertThat(reloadedB.paymentMethod()).isEqualTo(PaymentMethod.CASH);

        List<PaymentAttempt> attemptsA = attempts.findByOrder(orderA.id());
        List<PaymentAttempt> attemptsB = attempts.findByOrder(orderB.id());
        assertThat(attemptsA).singleElement().satisfies(attempt -> {
            assertThat(attempt.status()).isEqualTo(PaymentAttemptStatus.PAID);
            assertThat(attempt.amount()).isEqualByComparingTo("39.90");
            assertThat(attempt.channelTradeNo()).isEqualTo(TRADE_NO);
        });
        assertThat(attemptsB).singleElement().satisfies(attempt -> {
            assertThat(attempt.status()).isEqualTo(PaymentAttemptStatus.PAID);
            assertThat(attempt.amount()).isEqualByComparingTo("50.10");
            assertThat(attempt.channelTradeNo()).isEqualTo(TRADE_NO);
        });

        // Duplicate callback is a safe idempotent no-op
        assertThat(paymentService.handleNotify(notify)).isEqualTo("success");
        assertThat(attempts.findByOrder(orderA.id())).hasSize(1);
        assertThat(attempts.findByOrder(orderB.id())).hasSize(1);
    }

    @Test
    void partialOrderCancellationBeforePaymentInvalidatesGroupInPostgres() {
        ShopOrder orderA = savePendingCashOrder("202610020011", merchantAId, productAId, "30.00");
        ShopOrder orderB = savePendingCashOrder("202610020012", merchantBId, productBId, "70.00");

        var batch = paymentService.initiateBatchCash(
                BUYER_ID, List.of(orderA.id(), orderB.id()), OnlinePaymentChannel.WECHAT, null);

        lifecycleService.cancelByBuyer(BUYER_ID, orderA.id());

        PaymentGroup cancelled = paymentGroups.findById(batch.groupId()).orElseThrow();
        assertThat(cancelled.status()).isEqualTo(PaymentGroupStatus.CANCELLED);
        assertThat(cancelled.cancelledAt()).isEqualTo(FIXED_NOW);

        // Stale callback after cancellation must not mark orderB PAID
        assertThat(paymentService.handleNotify(signedNotify(batch.outTradeNo(), "100.00", TRADE_NO, "TRADE_SUCCESS")))
                .isEqualTo("success");
        assertThat(paymentGroups.findById(batch.groupId()).orElseThrow().status())
                .isEqualTo(PaymentGroupStatus.UNAPPLIED);
        assertThat(orders.findById(orderA.id()).orElseThrow().status()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(orders.findById(orderB.id()).orElseThrow().status()).isEqualTo(OrderStatus.PENDING_PAYMENT);
        assertThat(attempts.findByOrder(orderB.id())).isEmpty();
    }

    @Test
    void amountMismatchCallbackIsRejectedInPostgres() {
        ShopOrder orderA = savePendingCashOrder("202610020021", merchantAId, productAId, "45.00");
        ShopOrder orderB = savePendingCashOrder("202610020022", merchantBId, productBId, "55.00");

        var batch = paymentService.initiateBatchCash(
                BUYER_ID, List.of(orderA.id(), orderB.id()), OnlinePaymentChannel.ALIPAY, null);

        assertThat(paymentService.handleNotify(signedNotify(batch.outTradeNo(), "99.00", TRADE_NO, "TRADE_SUCCESS")))
                .isEqualTo("fail");

        PaymentGroup unchanged = paymentGroups.findById(batch.groupId()).orElseThrow();
        assertThat(unchanged.status()).isEqualTo(PaymentGroupStatus.CREATED);
        assertThat(unchanged.notifyCount()).isEqualTo(1);
        assertThat(orders.findById(orderA.id()).orElseThrow().status()).isEqualTo(OrderStatus.PENDING_PAYMENT);
        assertThat(orders.findById(orderB.id()).orElseThrow().status()).isEqualTo(OrderStatus.PENDING_PAYMENT);
    }

    @Test
    void batchInitiationAndSettlementRunConstantSqlStatementsForMultiOrderCartInPostgres() {
        int orderCount = 25;
        List<ShopOrder> cartOrders = new ArrayList<>(orderCount);
        BigDecimal expectedTotal = BigDecimal.ZERO;
        for (int i = 0; i < orderCount; i++) {
            long merchantId = (i % 2 == 0) ? merchantAId : merchantBId;
            long productId = (i % 2 == 0) ? productAId : productBId;
            String amount = String.format("%d.50", 10 + i);
            expectedTotal = expectedTotal.add(new BigDecimal(amount));
            cartOrders.add(savePendingCashOrder(
                    String.format("2026100210%02d", i), merchantId, productId, amount));
        }
        List<Long> orderIds = cartOrders.stream().map(ShopOrder::id).toList();

        // Create pre-existing open single-order attempts and an overlapping open group
        for (int i = 0; i < 5; i++) {
            paymentService.initiateCash(BUYER_ID, orderIds.get(i), OnlinePaymentChannel.ALIPAY);
        }
        var priorGroup = paymentService.initiateBatchCash(
                BUYER_ID, orderIds.subList(0, 5), OnlinePaymentChannel.ALIPAY, null);

        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.clear();

        var batch = paymentService.initiateBatchCash(BUYER_ID, orderIds, OnlinePaymentChannel.ALIPAY, null);
        long initiationStatements = stats.getPrepareStatementCount();
        assertThat(batch.totalAmount()).isEqualByComparingTo(expectedTotal);
        assertThat(batch.orderIds()).containsExactlyElementsOf(orderIds);
        // O(1) batch reads/locks/inserts instead of 8N-12N (200-300+ for 25 orders)
        assertThat(initiationStatements).isLessThanOrEqualTo(25L);

        stats.clear();
        Map<String, String> notify = signedNotify(
                batch.outTradeNo(), expectedTotal.toPlainString(), TRADE_NO, "TRADE_SUCCESS");
        assertThat(paymentService.handleNotify(notify)).isEqualTo("success");
        long settlementStatements = stats.getPrepareStatementCount();
        // O(1) ordered FOR UPDATE lock + bulk settlement writes instead of 200-300+ statements
        assertThat(settlementStatements).isLessThanOrEqualTo(20L);

        PaymentGroup settledGroup = paymentGroups.findById(batch.groupId()).orElseThrow();
        assertThat(settledGroup.status()).isEqualTo(PaymentGroupStatus.PAID);
        assertThat(settledGroup.channelTradeNo()).isEqualTo(TRADE_NO);
        assertThat(paymentGroups.findById(priorGroup.groupId()).orElseThrow().status())
                .isEqualTo(PaymentGroupStatus.CANCELLED);

        List<ShopOrder> reloadedOrders = orders.findAllByIds(orderIds);
        assertThat(reloadedOrders).hasSize(orderCount);
        for (ShopOrder order : reloadedOrders) {
            assertThat(order.status()).isEqualTo(OrderStatus.PAID);
            assertThat(order.paymentMethod()).isEqualTo(PaymentMethod.CASH);
            assertThat(order.paidAt()).isEqualTo(FIXED_NOW);
            List<PaymentAttempt> orderAttempts = attempts.findByOrder(order.id());
            assertThat(orderAttempts)
                    .filteredOn(a -> a.status() == PaymentAttemptStatus.PAID)
                    .singleElement()
                    .satisfies(paid -> {
                        assertThat(paid.amount()).isEqualByComparingTo(order.totalAmount());
                        assertThat(paid.channelTradeNo()).isEqualTo(TRADE_NO);
                    });
            assertThat(orderAttempts)
                    .filteredOn(a -> a.status() == PaymentAttemptStatus.CREATED)
                    .isEmpty();
            assertThat(orders.findEvents(order.id())).hasSize(1);
        }

        // Second callback with a different tradeNo records duplicate-receipt events in O(1) statements
        stats.clear();
        assertThat(paymentService.handleNotify(signedNotify(
                batch.outTradeNo(), expectedTotal.toPlainString(), "2026092122001499999", "TRADE_SUCCESS")))
                .isEqualTo("success");
        assertThat(stats.getPrepareStatementCount()).isLessThanOrEqualTo(15L);
        for (Long orderId : orderIds) {
            assertThat(orders.findEvents(orderId)).hasSize(2);
        }
    }

    private ShopOrder savePendingCashOrder(String orderNo, long merchantId, long productId, String amount) {
        return orders.save(OrderTestFixtures.pendingOrder(orderNo, BUYER_ID, merchantId,
                List.of(OrderLine.of(productId, null, "周边-" + orderNo, "标准款",
                        new BigDecimal(amount), null, 1)), "key-" + orderNo, FIXED_NOW));
    }

    private static Map<String, String> signedNotify(String outTradeNo, String money, String tradeNo, String status) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("pid", "1001");
        params.put("out_trade_no", outTradeNo);
        params.put("trade_no", tradeNo);
        params.put("trade_status", status);
        params.put("money", money);
        params.put("timestamp", Long.toString(Instant.now().getEpochSecond()));
        params.put("sign_type", "RSA");
        params.put("sign", EpaySigner.sign(params, PaymentTestKeys.PLATFORM_PRIVATE));
        return params;
    }

    private static OrderPersistencePort createOrderAdapter(JpaRepositoryFactory repos,
                                                           PlatformTransactionManager txManager) throws Exception {
        Class<?> orderRepoClass = Class.forName(
                "com.eypasoft.euframe.commerce.order.adapter.out.persistence.ShopOrderRepository");
        Class<?> lineRepoClass = Class.forName(
                "com.eypasoft.euframe.commerce.order.adapter.out.persistence.OrderLineRepository");
        Class<?> shipmentRepoClass = Class.forName(
                "com.eypasoft.euframe.commerce.order.adapter.out.persistence.OrderShipmentRepository");
        Class<?> eventRepoClass = Class.forName(
                "com.eypasoft.euframe.commerce.order.adapter.out.persistence.OrderEventRepository");
        Class<?> orderAdapterClass = Class.forName(
                "com.eypasoft.euframe.commerce.order.adapter.out.persistence.JpaOrderStorageAdapter");
        Constructor<?> ctor = orderAdapterClass.getDeclaredConstructor(
                orderRepoClass, lineRepoClass, eventRepoClass, shipmentRepoClass);
        ctor.setAccessible(true);
        return (OrderPersistencePort) ctor.newInstance(
                transactional(repos.getRepository(orderRepoClass), txManager),
                transactional(repos.getRepository(lineRepoClass), txManager),
                transactional(repos.getRepository(eventRepoClass), txManager),
                transactional(repos.getRepository(shipmentRepoClass), txManager));
    }

    private static PaymentAttemptPersistencePort createAttemptAdapter(JpaRepositoryFactory repos,
                                                                      PlatformTransactionManager txManager) throws Exception {
        Class<?> repoClass = Class.forName(
                "com.eypasoft.euframe.commerce.payment.adapter.out.persistence.PaymentAttemptRepository");
        Class<?> adapterClass = Class.forName(
                "com.eypasoft.euframe.commerce.payment.adapter.out.persistence.JpaPaymentAttemptStorageAdapter");
        Constructor<?> ctor = adapterClass.getDeclaredConstructor(repoClass);
        ctor.setAccessible(true);
        return (PaymentAttemptPersistencePort) ctor.newInstance(
                transactional(repos.getRepository(repoClass), txManager));
    }

    private static PaymentGroupPersistencePort createPaymentGroupAdapter(JpaRepositoryFactory repos,
                                                                         PlatformTransactionManager txManager) throws Exception {
        Class<?> groupRepoClass = Class.forName(
                "com.eypasoft.euframe.commerce.payment.adapter.out.persistence.PaymentGroupRepository");
        Class<?> groupOrderRepoClass = Class.forName(
                "com.eypasoft.euframe.commerce.payment.adapter.out.persistence.PaymentGroupOrderRepository");
        Class<?> adapterClass = Class.forName(
                "com.eypasoft.euframe.commerce.payment.adapter.out.persistence.JpaPaymentGroupStorageAdapter");
        Constructor<?> ctor = adapterClass.getDeclaredConstructor(groupRepoClass, groupOrderRepoClass);
        ctor.setAccessible(true);
        return (PaymentGroupPersistencePort) ctor.newInstance(
                transactional(repos.getRepository(groupRepoClass), txManager),
                transactional(repos.getRepository(groupOrderRepoClass), txManager));
    }

    @SuppressWarnings("unchecked")
    private static <T> T transactional(T repository, PlatformTransactionManager transactions) {
        ProxyFactory proxy = new ProxyFactory(repository);
        proxy.addAdvice(new TransactionInterceptor(transactions, new AnnotationTransactionAttributeSource()));
        return (T) proxy.getProxy();
    }

    private static long insertAndReturnId(String sql) {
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

    private static void executeSql(String sql) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (SQLException exception) {
            throw new IllegalStateException(exception.getMessage(), exception);
        }
    }
}
