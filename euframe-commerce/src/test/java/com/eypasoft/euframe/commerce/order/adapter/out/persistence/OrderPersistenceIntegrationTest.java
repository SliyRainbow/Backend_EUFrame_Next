package com.eypasoft.euframe.commerce.order.adapter.out.persistence;

import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort.OrderHeader;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort.PendingOrderCandidate;
import com.eypasoft.euframe.commerce.order.domain.OrderActor;
import com.eypasoft.euframe.commerce.order.domain.OrderCharges;
import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.order.domain.OrderShipment;
import com.eypasoft.euframe.commerce.order.domain.OrderTestFixtures;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;

/**
 * 订单聚合在真实 PostgreSQL 上的持久化语义。
 *
 * <p>特意跑真库而不是内存库：本用例要证的几件事——快照行在商品删除后保留
 * （SET NULL）、幂等唯一索引、行总额 CHECK、事件只追加——都是数据库约束在兜底，
 * 在 H2 上行为不同，绿灯会是假的。</p>
 *
 * <p>商品与规格是原生 SQL 夹具：本类的焦点是订单持久化，商品侧的行为由
 * {@code ProductPersistenceIntegrationTest} 覆盖，不借道它的包私有适配器。</p>
 */
class OrderPersistenceIntegrationTest {

    private static final long BUYER_ID = 9961L;
    private static final long OWNER_ID = 9962L;
    /** 第二家店的店主：跨商户结算要两家店。 */
    private static final long SECOND_OWNER_ID = 9963L;
    private static final Instant FIXED_NOW = Instant.parse("2026-09-20T12:00:00Z");

    private EntityManagerFactory entityManagerFactory;
    private PlatformTransactionManager transactions;
    private OrderPersistencePort orders;
    private List<String> executedSql;
    private long merchantId;

    @BeforeEach
    void setUp() {
        DataSource source = PostgresIntegrationDatabase.dataSource();
        executedSql = new CopyOnWriteArrayList<>();
        LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(source);
        factory.setPackagesToScan(CartItemEntity.class.getPackageName());
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.setJpaPropertyMap(Map.of(
                "hibernate.session_factory.statement_inspector",
                (StatementInspector) sql -> {
                    executedSql.add(sql);
                    return sql;
                }));
        factory.afterPropertiesSet();
        entityManagerFactory = factory.getObject();

        transactions = new JpaTransactionManager(entityManagerFactory);
        var sharedEm = SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory);
        JpaRepositoryFactory repositories = new JpaRepositoryFactory(sharedEm);
        orders = new JpaOrderStorageAdapter(
                transactional(repositories.getRepository(ShopOrderRepository.class), transactions),
                transactional(repositories.getRepository(OrderLineRepository.class), transactions),
                transactional(repositories.getRepository(OrderEventRepository.class), transactions),
                transactional(repositories.getRepository(OrderShipmentRepository.class), transactions),
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC));

        for (long id : new long[]{BUYER_ID, OWNER_ID, SECOND_OWNER_ID}) {
            executeSql("INSERT INTO identity.user_account (id, password, role, status, created_at,"
                    + " updated_at, username, version, token_version)"
                    + " VALUES (" + id + ", 'x', 'USER', 1, now(), now(), 'order_probe_" + id + "', 0, 1)");
        }
        merchantId = insertMerchant(OWNER_ID);
    }

    @AfterEach
    void tearDown() {
        // 顺序即依赖方向：事件/行引用订单、订单引用买家与商户、商品引用商户、商户引用账号。
        executeSql("DELETE FROM commerce.after_sale WHERE order_id IN"
                + " (SELECT id FROM commerce.shop_order WHERE buyer_user_id IN (" + BUYER_ID + ", " + OWNER_ID + "))");
        executeSql("DELETE FROM commerce.order_event WHERE order_id IN"
                + " (SELECT id FROM commerce.shop_order WHERE buyer_user_id IN (" + BUYER_ID + ", " + OWNER_ID + "))");
        executeSql("DELETE FROM commerce.order_line WHERE order_id IN"
                + " (SELECT id FROM commerce.shop_order WHERE buyer_user_id IN (" + BUYER_ID + ", " + OWNER_ID + "))");
        executeSql("DELETE FROM commerce.order_shipment WHERE order_id IN"
                + " (SELECT id FROM commerce.shop_order WHERE buyer_user_id IN (" + BUYER_ID + ", " + OWNER_ID + "))");
        executeSql("DELETE FROM commerce.shop_order WHERE buyer_user_id IN (" + BUYER_ID + ", " + OWNER_ID + ")");
        executeSql("DELETE FROM commerce.shipping_address WHERE user_id = " + BUYER_ID);
        executeSql("DELETE FROM commerce.product_sku WHERE product_id IN"
                + " (SELECT id FROM commerce.product WHERE merchant_id = " + merchantId + ")");
        executeSql("DELETE FROM commerce.product WHERE merchant_id = " + merchantId);
        executeSql("DELETE FROM commerce.merchant WHERE owner_user_id IN (" + OWNER_ID + ", " + SECOND_OWNER_ID + ")");
        executeSql("DELETE FROM identity.user_account WHERE id IN ("
                + BUYER_ID + ", " + OWNER_ID + ", " + SECOND_OWNER_ID + ")");
        entityManagerFactory.close();
    }

    @Test
    void savingAssignsIdsAndRoundTripsTheWholeAggregate() {
        ShopOrder saved = orders.save(OrderTestFixtures.pendingOrder("202609200001", BUYER_ID, merchantId,
                List.of(line(null, null, "亚克力立牌", "标准款", "39.90", null, 2),
                        line(null, null, "金属徽章", "标准款", "15.00", 500L, 1)),
                "key-1", FIXED_NOW));

        assertThat(saved.id()).isPositive();
        assertThat(saved.lines()).allSatisfy(line -> assertThat(line.id()).isPositive());

        ShopOrder reloaded = orders.findById(saved.id()).orElseThrow();
        assertThat(reloaded.status()).isEqualTo(OrderStatus.PENDING_PAYMENT);
        assertThat(reloaded.totalAmount()).isEqualByComparingTo("94.80");
        assertThat(reloaded.totalPoints()).isEqualTo(500L);
        assertThat(reloaded.lines()).hasSize(2);
        assertThat(reloaded.lines().getFirst().productTitle()).isEqualTo("亚克力立牌");
        assertThat(reloaded.idempotencyKey()).isEqualTo("key-1");
        assertThat(saved.createdAt()).isEqualTo(FIXED_NOW);
        assertThat(reloaded.createdAt()).isEqualTo(FIXED_NOW);

        reloaded.markPaid(PaymentMethod.CASH, FIXED_NOW.plusSeconds(60));
        ShopOrder paid = orders.save(reloaded);
        assertThat(paid.createdAt()).isEqualTo(FIXED_NOW);
        ShopOrder paidReloaded = orders.findById(saved.id()).orElseThrow();
        assertThat(paidReloaded.createdAt()).isEqualTo(FIXED_NOW);
        // 退款要原路退回：付款方式随订单落库
        assertThat(paidReloaded.paymentMethod()).isEqualTo(PaymentMethod.CASH);
    }

    @Test
    void looksUpTheSkuNameSnapshotsOfLinesInOneQuery() {
        ShopOrder saved = orders.save(OrderTestFixtures.pendingOrder("202609240001", BUYER_ID, merchantId,
                List.of(line(null, null, "亚克力立牌", "云宝黛西款", "39.00", null, 1),
                        line(null, null, "亚克力立牌", "紫悦款", "39.00", null, 1)), null, FIXED_NOW));
        List<Long> lineIds = saved.lines().stream().map(OrderLine::id).toList();

        // 评价列表靠它显示"购买规格"；查不到的 id 不出现在结果里
        assertThat(orders.findSkuNamesByLineIds(List.of(lineIds.get(0), lineIds.get(1), 987_654_321L)))
                .containsOnly(entry(lineIds.get(0), "云宝黛西款"), entry(lineIds.get(1), "紫悦款"));
        assertThat(orders.findSkuNamesByLineIds(List.of())).isEmpty();
    }

    @Test
    void findHeadersByIdsAndFindOrderNosByIdsQueryOnlyShopOrderTable() {
        ShopOrder cashOrder = OrderTestFixtures.pendingOrder("202609260001", BUYER_ID, merchantId,
                List.of(line(null, null, "亚克力立牌", "标准款", "39.90", 400L, 2)), "key-proj-1", FIXED_NOW);
        cashOrder.markPaid(PaymentMethod.CASH, FIXED_NOW.plusSeconds(30));
        ShopOrder savedCash = orders.save(cashOrder);

        ShopOrder pendingOrder = orders.save(OrderTestFixtures.pendingOrder("202609260002", BUYER_ID, merchantId,
                List.of(line(null, null, "金属徽章", "标准款", "15.00", 500L, 1)), "key-proj-2", FIXED_NOW));

        executedSql.clear();
        Map<Long, OrderHeader> headers = orders.findHeadersByIds(List.of(savedCash.id(), pendingOrder.id(), 987_654_321L));
        List<String> headerQueries = List.copyOf(executedSql);

        assertThat(headers).hasSize(2);
        assertThat(headers.get(savedCash.id())).satisfies(header -> {
            assertThat(header.id()).isEqualTo(savedCash.id());
            assertThat(header.orderNo()).isEqualTo("202609260001");
            assertThat(header.buyerUserId()).isEqualTo(BUYER_ID);
            assertThat(header.merchantId()).isEqualTo(merchantId);
            assertThat(header.paymentMethod()).isEqualTo(PaymentMethod.CASH);
            assertThat(header.totalAmount()).isEqualByComparingTo("79.80");
            assertThat(header.totalPoints()).isEqualTo(800L);
        });
        assertThat(headers.get(pendingOrder.id())).satisfies(header -> {
            assertThat(header.id()).isEqualTo(pendingOrder.id());
            assertThat(header.orderNo()).isEqualTo("202609260002");
            assertThat(header.paymentMethod()).isNull();
            assertThat(header.totalAmount()).isEqualByComparingTo("15.00");
            assertThat(header.totalPoints()).isEqualTo(500L);
        });
        assertThat(headerQueries).singleElement().satisfies(sql -> {
            String lower = sql.toLowerCase(Locale.ROOT);
            assertThat(lower).contains("shop_order");
            assertThat(lower).doesNotContain("order_line");
            assertThat(lower).doesNotContain("order_shipment");
        });

        executedSql.clear();
        Map<Long, String> orderNos = orders.findOrderNosByIds(List.of(savedCash.id(), pendingOrder.id(), 987_654_321L));
        List<String> orderNoQueries = List.copyOf(executedSql);

        assertThat(orderNos).containsOnly(
                entry(savedCash.id(), "202609260001"),
                entry(pendingOrder.id(), "202609260002"));
        assertThat(orderNoQueries).singleElement().satisfies(sql -> {
            String lower = sql.toLowerCase(Locale.ROOT);
            assertThat(lower).contains("shop_order");
            assertThat(lower).doesNotContain("order_line");
            assertThat(lower).doesNotContain("order_shipment");
        });

        executedSql.clear();
        assertThat(orders.findHeadersByIds(List.of())).isEmpty();
        assertThat(orders.findOrderNosByIds(List.of())).isEmpty();
        assertThat(executedSql).isEmpty();
    }

    @Test
    void sweepProjectionQueriesReturnOrderedCandidatesWithoutHydratingLinesOrFullAggregates() {
        Instant oldestCreated = FIXED_NOW.minusSeconds(3600);
        Instant olderCreated = FIXED_NOW.minusSeconds(2400);
        Instant freshCreated = FIXED_NOW.minusSeconds(300);

        ShopOrder oldestPending = orders.save(OrderTestFixtures.pendingOrder("202609270001", BUYER_ID, merchantId,
                List.of(line(null, null, "亚克力立牌", "标准款", "39.90", null, 1)), "key-sweep-p1", oldestCreated));
        ShopOrder olderPending = orders.save(OrderTestFixtures.pendingOrder("202609270002", BUYER_ID, merchantId,
                List.of(line(null, null, "金属徽章", "标准款", "15.00", null, 1)), "key-sweep-p2", olderCreated));
        orders.save(OrderTestFixtures.pendingOrder("202609270003", BUYER_ID, merchantId,
                List.of(line(null, null, "帆布包", "标准款", "59.00", null, 1)), "key-sweep-p3", freshCreated));

        Instant pendingCutoff = FIXED_NOW.minusSeconds(1800);
        executedSql.clear();
        List<PendingOrderCandidate> pendingCandidates = orders.findPendingCandidatesBefore(pendingCutoff, 10);
        List<String> pendingQueries = List.copyOf(executedSql);

        assertThat(pendingCandidates).containsExactly(
                new PendingOrderCandidate(oldestPending.id(), oldestCreated),
                new PendingOrderCandidate(olderPending.id(), olderCreated));
        assertThat(orders.findPendingCandidatesBefore(pendingCutoff, 1))
                .containsExactly(new PendingOrderCandidate(oldestPending.id(), oldestCreated));
        assertThat(pendingQueries).singleElement().satisfies(sql -> {
            String lower = sql.toLowerCase(Locale.ROOT);
            assertThat(lower).contains("shop_order");
            assertThat(lower).doesNotContain("order_line");
            assertThat(lower).doesNotContain("order_shipment");
        });

        Instant shippedOldest = FIXED_NOW.minusSeconds(86400 * 20L);
        Instant shippedOlder = FIXED_NOW.minusSeconds(86400 * 18L);
        Instant shippedHeld = FIXED_NOW.minusSeconds(86400 * 19L);
        Instant shippedFresh = FIXED_NOW.minusSeconds(86400 * 2L);

        ShopOrder s1 = OrderTestFixtures.pendingOrder("202609270011", BUYER_ID, merchantId,
                List.of(line(null, null, "商品A", "默认", "20.00", null, 1)), "key-sweep-s1", shippedOldest.minusSeconds(60));
        s1.markPaid(PaymentMethod.CASH, shippedOldest.minusSeconds(30));
        s1.ship("顺丰速运", "SF-SWEEP-1", null, shippedOldest);
        ShopOrder savedS1 = orders.save(s1);

        ShopOrder s2 = OrderTestFixtures.pendingOrder("202609270012", BUYER_ID, merchantId,
                List.of(line(null, null, "商品B", "默认", "20.00", null, 1)), "key-sweep-s2", shippedOlder.minusSeconds(60));
        s2.markPaid(PaymentMethod.CASH, shippedOlder.minusSeconds(30));
        s2.ship("顺丰速运", "SF-SWEEP-2", null, shippedOlder);
        ShopOrder savedS2 = orders.save(s2);

        ShopOrder held = OrderTestFixtures.pendingOrder("202609270013", BUYER_ID, merchantId,
                List.of(line(null, null, "商品C", "默认", "20.00", null, 1)), "key-sweep-s3", shippedHeld.minusSeconds(60));
        held.markPaid(PaymentMethod.CASH, shippedHeld.minusSeconds(30));
        held.ship("顺丰速运", "SF-SWEEP-3", null, shippedHeld);
        ShopOrder savedHeld = orders.save(held);
        executeSql("INSERT INTO commerce.after_sale (order_id, type, status, reason, due_at) VALUES ("
                + savedHeld.id() + ", 'REFUND_ONLY', 'REQUESTED', '有破损', now())");

        ShopOrder freshShipped = OrderTestFixtures.pendingOrder("202609270014", BUYER_ID, merchantId,
                List.of(line(null, null, "商品D", "默认", "20.00", null, 1)), "key-sweep-s4", shippedFresh.minusSeconds(60));
        freshShipped.markPaid(PaymentMethod.CASH, shippedFresh.minusSeconds(30));
        freshShipped.ship("顺丰速运", "SF-SWEEP-4", null, shippedFresh);
        orders.save(freshShipped);

        Instant shippedCutoff = FIXED_NOW.minusSeconds(86400 * 15L);
        executedSql.clear();
        List<Long> shippedIds = orders.findShippedIdsBefore(shippedCutoff, 10);
        List<String> shippedQueries = List.copyOf(executedSql);

        assertThat(shippedIds).containsExactly(savedS1.id(), savedS2.id());
        assertThat(orders.findShippedIdsBefore(shippedCutoff, 1)).containsExactly(savedS1.id());
        assertThat(shippedQueries).singleElement().satisfies(sql -> {
            String lower = sql.toLowerCase(Locale.ROOT);
            assertThat(lower).contains("shop_order");
            assertThat(lower).doesNotContain("order_line");
            assertThat(lower).doesNotContain("select o.*");
        });

        executedSql.clear();
        assertThat(orders.findPendingCandidatesBefore(pendingCutoff, 0)).isEmpty();
        assertThat(orders.findShippedIdsBefore(shippedCutoff, 0)).isEmpty();
        assertThat(executedSql).isEmpty();
    }

    @Test
    void buyerStatusFilterRunsBeforePaginationAndKeepsOwnershipAndCounts() {
        var paidIds = new java.util.ArrayList<Long>();
        for (int i = 0; i < 4; i++) {
            var order = OrderTestFixtures.pendingOrder("buyer-filter-" + i, BUYER_ID, merchantId,
                    List.of(line(null, null, "Item", "Default", "10.00", null, 1)), null, FIXED_NOW);
            if (i % 2 == 0) order.markPaid(PaymentMethod.BALANCE, FIXED_NOW);
            var saved = orders.save(order);
            if (i % 2 == 0) paidIds.add(saved.id());
        }
        var first = orders.findByBuyer(BUYER_ID, OrderStatus.PAID, new PageWindow(0, 1));
        assertThat(first.content()).extracting(ShopOrder::id).containsExactly(paidIds.get(1));
        assertThat(first.totalElements()).isEqualTo(2);
        assertThat(orders.findByBuyer(BUYER_ID, OrderStatus.PAID, new PageWindow(1, 1)).content())
                .extracting(ShopOrder::id).containsExactly(paidIds.getFirst());
        assertThat(orders.findByBuyer(OWNER_ID, OrderStatus.PAID, new PageWindow(0, 1)).content()).isEmpty();
        assertThat(orders.findByBuyer(BUYER_ID, null, new PageWindow(0, 1)).totalElements()).isEqualTo(4);
    }

    @Test
    void buyerKeywordSearchMatchesFieldsCaseInsensitivelyWithStatusEscapingAndIsolation() {
        long secondMerchantId = insertMerchant(SECOND_OWNER_ID, "Celestia 50%_!Shop");

        ShopOrder orderByNoAndTitle = OrderTestFixtures.pendingOrder("ORD-Alpha-001", BUYER_ID, merchantId,
                List.of(line(null, null, "Twilight Acrylic Stand", "Deluxe_Edition", "39.90", null, 1),
                        line(null, null, "Twilight Keychain", "Mini", "15.00", null, 1)),
                null, FIXED_NOW);
        orderByNoAndTitle.markPaid(PaymentMethod.BALANCE, FIXED_NOW);
        ShopOrder savedAlpha = orders.save(orderByNoAndTitle);

        ShopOrder orderBySkuAndMerchant = OrderTestFixtures.pendingOrder("ORD-Beta-002", BUYER_ID, secondMerchantId,
                List.of(line(null, null, "Artbook 100% Cotton", "Rainbow!Special", "88.00", null, 1)),
                null, FIXED_NOW.plusSeconds(10));
        ShopOrder savedBeta = orders.save(orderBySkuAndMerchant);

        ShopOrder orderSecondPaid = OrderTestFixtures.pendingOrder("ORD-Alpha-003", BUYER_ID, secondMerchantId,
                List.of(line(null, null, "Twilight Poster", "Large", "25.00", null, 1)),
                null, FIXED_NOW.plusSeconds(20));
        orderSecondPaid.markPaid(PaymentMethod.CASH, FIXED_NOW.plusSeconds(20));
        ShopOrder savedGamma = orders.save(orderSecondPaid);

        ShopOrder otherBuyerOrder = OrderTestFixtures.pendingOrder("ORD-Alpha-999", OWNER_ID, secondMerchantId,
                List.of(line(null, null, "Twilight Acrylic Stand", "Deluxe_Edition", "39.90", null, 1)),
                null, FIXED_NOW.plusSeconds(30));
        orders.save(otherBuyerOrder);

        // Order number (case-insensitive)
        var byOrderNo = orders.findByBuyer(BUYER_ID, null, "ord-beta", new PageWindow(0, 10));
        assertThat(byOrderNo.totalElements()).isEqualTo(1);
        assertThat(byOrderNo.content()).extracting(ShopOrder::id).containsExactly(savedBeta.id());

        // Product title across multi-line order: no duplicate rows, descending id order, pagination preserved
        var byTitlePage0 = orders.findByBuyer(BUYER_ID, null, "twilight", new PageWindow(0, 1));
        assertThat(byTitlePage0.totalElements()).isEqualTo(2);
        assertThat(byTitlePage0.content()).extracting(ShopOrder::id).containsExactly(savedGamma.id());
        var byTitlePage1 = orders.findByBuyer(BUYER_ID, null, "twilight", new PageWindow(1, 1));
        assertThat(byTitlePage1.totalElements()).isEqualTo(2);
        assertThat(byTitlePage1.content()).extracting(ShopOrder::id).containsExactly(savedAlpha.id());

        // SKU name (case-insensitive + literal underscore)
        var bySku = orders.findByBuyer(BUYER_ID, null, "deluxe_edition", new PageWindow(0, 10));
        assertThat(bySku.totalElements()).isEqualTo(1);
        assertThat(bySku.content()).extracting(ShopOrder::id).containsExactly(savedAlpha.id());
        assertThat(orders.findByBuyer(BUYER_ID, null, "deluxeXedition", new PageWindow(0, 10)).content()).isEmpty();

        // Merchant display_name + wildcard escaping (%, _, ! treated literally)
        var byMerchantWildcards = orders.findByBuyer(BUYER_ID, null, "50%_!shop", new PageWindow(0, 10));
        assertThat(byMerchantWildcards.totalElements()).isEqualTo(2);
        assertThat(byMerchantWildcards.content()).extracting(ShopOrder::id)
                .containsExactly(savedGamma.id(), savedBeta.id());
        assertThat(orders.findByBuyer(BUYER_ID, null, "%", new PageWindow(0, 10)).content())
                .extracting(ShopOrder::id).containsExactly(savedGamma.id(), savedBeta.id());
        assertThat(orders.findByBuyer(BUYER_ID, null, "100%", new PageWindow(0, 10)).content())
                .extracting(ShopOrder::id).containsExactly(savedBeta.id());
        assertThat(orders.findByBuyer(BUYER_ID, null, "rainbow!special", new PageWindow(0, 10)).content())
                .extracting(ShopOrder::id).containsExactly(savedBeta.id());

        // Combined status + keyword
        var byStatusAndMerchant = orders.findByBuyer(BUYER_ID, OrderStatus.PAID, "celestia", new PageWindow(0, 10));
        assertThat(byStatusAndMerchant.totalElements()).isEqualTo(1);
        assertThat(byStatusAndMerchant.content()).extracting(ShopOrder::id).containsExactly(savedGamma.id());

        // Empty / whitespace-only keyword behaves identically to null
        assertThat(orders.findByBuyer(BUYER_ID, null, "", new PageWindow(0, 10)).totalElements()).isEqualTo(3);
        assertThat(orders.findByBuyer(BUYER_ID, null, "   ", new PageWindow(0, 10)).totalElements()).isEqualTo(3);

        // Empty page on page 0 (no matches)
        var noMatchPage0 = orders.findByBuyer(BUYER_ID, null, "no-such-order-xyz", new PageWindow(0, 10));
        assertThat(noMatchPage0.content()).isEmpty();
        assertThat(noMatchPage0.totalElements()).isZero();

        // Out-of-range page (page > 0) falls back to exact totalElements for both status-null and status-filtered searches
        var byTitleOutOfRange = orders.findByBuyer(BUYER_ID, null, "twilight", new PageWindow(5, 1));
        assertThat(byTitleOutOfRange.content()).isEmpty();
        assertThat(byTitleOutOfRange.totalElements()).isEqualTo(2);

        var byStatusAndMerchantOutOfRange = orders.findByBuyer(BUYER_ID, OrderStatus.PAID, "celestia", new PageWindow(3, 1));
        assertThat(byStatusAndMerchantOutOfRange.content()).isEmpty();
        assertThat(byStatusAndMerchantOutOfRange.totalElements()).isEqualTo(1);

        var noMatchOutOfRange = orders.findByBuyer(BUYER_ID, OrderStatus.PAID, "no-such-order-xyz", new PageWindow(2, 1));
        assertThat(noMatchOutOfRange.content()).isEmpty();
        assertThat(noMatchOutOfRange.totalElements()).isZero();

        // Buyer isolation
        assertThat(orders.findByBuyer(OWNER_ID, null, "twilight", new PageWindow(0, 10)).content())
                .extracting(ShopOrder::orderNo).containsExactly("ORD-Alpha-999");
        assertThat(orders.findByBuyer(OWNER_ID, null, "ord-beta", new PageWindow(0, 10)).content()).isEmpty();

        // Trigram indexes backing case-insensitive substring search exist in commerce schema
        assertThat(queryIndexNames("commerce")).contains(
                "idx_shop_order_order_no_trgm",
                "idx_order_line_product_title_trgm",
                "idx_order_line_sku_name_trgm",
                "idx_merchant_display_name_trgm");
    }

    @Test
    void buyerKeywordSearchUsesInitPlansWithoutCorrelatedSubPlans() throws NoSuchMethodException {
        long secondMerchantId = insertMerchant(SECOND_OWNER_ID, "Luna 50%_\\Studio");

        ShopOrder matchedByOrderNo = OrderTestFixtures.pendingOrder("ORD-InitPlan-001", BUYER_ID, merchantId,
                List.of(line(null, null, "Plain Badge", "Basic", "12.00", null, 1)),
                null, FIXED_NOW);
        matchedByOrderNo.markPaid(PaymentMethod.BALANCE, FIXED_NOW);
        ShopOrder savedOrderNo = orders.save(matchedByOrderNo);

        ShopOrder matchedByTitle = OrderTestFixtures.pendingOrder("ORD-Other-002", BUYER_ID, merchantId,
                List.of(line(null, null, "InitPlan Acrylic 100%_\\Stand", "Regular", "39.90", null, 1)),
                null, FIXED_NOW.plusSeconds(10));
        matchedByTitle.markPaid(PaymentMethod.CASH, FIXED_NOW.plusSeconds(10));
        ShopOrder savedTitle = orders.save(matchedByTitle);

        ShopOrder matchedBySku = OrderTestFixtures.pendingOrder("ORD-Other-003", BUYER_ID, merchantId,
                List.of(line(null, null, "Poster", "InitPlan_Deluxe", "25.00", null, 1)),
                null, FIXED_NOW.plusSeconds(20));
        ShopOrder savedSku = orders.save(matchedBySku);

        ShopOrder matchedByMerchant = OrderTestFixtures.pendingOrder("ORD-Other-004", BUYER_ID, secondMerchantId,
                List.of(line(null, null, "Keychain", "Mini", "15.00", null, 1)),
                null, FIXED_NOW.plusSeconds(30));
        matchedByMerchant.markPaid(PaymentMethod.BALANCE, FIXED_NOW.plusSeconds(30));
        ShopOrder savedMerchant = orders.save(matchedByMerchant);

        // Functional checks across all four fields, status filter, and escaped wildcards (%, _, \)
        assertThat(orders.findByBuyer(BUYER_ID, OrderStatus.PAID, "initplan", new PageWindow(0, 10)).content())
                .extracting(ShopOrder::id).containsExactly(savedTitle.id(), savedOrderNo.id());
        assertThat(orders.findByBuyer(BUYER_ID, OrderStatus.PENDING_PAYMENT, "initplan_deluxe", new PageWindow(0, 10)).content())
                .extracting(ShopOrder::id).containsExactly(savedSku.id());
        assertThat(orders.findByBuyer(BUYER_ID, OrderStatus.PAID, "50%_\\studio", new PageWindow(0, 10)).content())
                .extracting(ShopOrder::id).containsExactly(savedMerchant.id());
        assertThat(orders.findByBuyer(BUYER_ID, OrderStatus.PAID, "100%_\\stand", new PageWindow(0, 10)).content())
                .extracting(ShopOrder::id).containsExactly(savedTitle.id());

        executeSql("SELECT gin_clean_pending_list('commerce.idx_shop_order_order_no_trgm')");
        executeSql("SELECT gin_clean_pending_list('commerce.idx_order_line_product_title_trgm')");
        executeSql("SELECT gin_clean_pending_list('commerce.idx_order_line_sku_name_trgm')");
        executeSql("SELECT gin_clean_pending_list('commerce.idx_merchant_display_name_trgm')");
        executeSql("ANALYZE commerce.shop_order");
        executeSql("ANALYZE commerce.order_line");
        executeSql("ANALYZE commerce.merchant");

        String searchSql = bindBuyerSearchParams(
                ShopOrderRepository.class.getDeclaredMethod(
                        "searchByBuyerIds", Long.class, String.class, String.class, int.class, long.class)
                        .getAnnotation(Query.class).value(),
                BUYER_ID, null, "%initplan%", 10, 0L);
        String searchByStatusSql = bindBuyerSearchParams(
                ShopOrderRepository.class.getDeclaredMethod(
                        "searchByBuyerIds", Long.class, String.class, String.class, int.class, long.class)
                        .getAnnotation(Query.class).value(),
                BUYER_ID, "PAID", "%initplan%", 10, 0L);
        String countSql = bindBuyerSearchParams(
                ShopOrderRepository.class.getDeclaredMethod(
                        "countSearchByBuyer", Long.class, String.class, String.class)
                        .getAnnotation(Query.class).value(),
                BUYER_ID, null, "%initplan%", 10, 0L);
        String countByStatusSql = bindBuyerSearchParams(
                ShopOrderRepository.class.getDeclaredMethod(
                        "countSearchByBuyer", Long.class, String.class, String.class)
                        .getAnnotation(Query.class).value(),
                BUYER_ID, "PAID", "%initplan%", 10, 0L);

        String searchPlan = explainAnalyze(searchSql);
        String searchByStatusPlan = explainAnalyze(searchByStatusSql);
        String countPlan = explainAnalyze(countSql);
        String countByStatusPlan = explainAnalyze(countByStatusSql);

        assertThat(searchPlan)
                .as("searchByBuyerIds (status=null) EXPLAIN (ANALYZE, BUFFERS):\n%s", searchPlan)
                .contains("InitPlan")
                .doesNotContain("SubPlan")
                .contains("idx_shop_order_buyer")
                .contains("idx_order_line_product_title_trgm")
                .contains("idx_order_line_sku_name_trgm")
                .contains("idx_merchant_display_name_trgm");
        assertThat(searchByStatusPlan)
                .as("searchByBuyerIds (status=PAID) EXPLAIN (ANALYZE, BUFFERS):\n%s", searchByStatusPlan)
                .contains("InitPlan")
                .doesNotContain("SubPlan")
                .contains("idx_order_line_product_title_trgm")
                .contains("idx_order_line_sku_name_trgm")
                .contains("idx_merchant_display_name_trgm");
        assertThat(countPlan)
                .as("countSearchByBuyer (status=null) EXPLAIN (ANALYZE, BUFFERS):\n%s", countPlan)
                .contains("InitPlan")
                .doesNotContain("SubPlan")
                .contains("idx_shop_order_buyer")
                .contains("idx_order_line_product_title_trgm")
                .contains("idx_order_line_sku_name_trgm")
                .contains("idx_merchant_display_name_trgm");
        assertThat(countByStatusPlan)
                .as("countSearchByBuyer (status=PAID) EXPLAIN (ANALYZE, BUFFERS):\n%s", countByStatusPlan)
                .contains("InitPlan")
                .doesNotContain("SubPlan")
                .contains("idx_order_line_product_title_trgm")
                .contains("idx_order_line_sku_name_trgm")
                .contains("idx_merchant_display_name_trgm");
    }

    @Test
    void theIdempotencyUniqueIndexIsTheLastLineOfDefence() {
        orders.save(OrderTestFixtures.pendingOrder("202609200002", BUYER_ID, merchantId,
                List.of(line(null, null, "亚克力立牌", "标准款", "39.90", null, 1)), "key-dup", FIXED_NOW));

        // 绕过应用层的先查后插：同一买家同一幂等键的第二张单必须被数据库拒绝
        assertThatThrownBy(() -> executeSql(
                "INSERT INTO commerce.shop_order (order_no, buyer_user_id, merchant_id, idempotency_key)"
                        + " VALUES ('202609200003', " + BUYER_ID + ", " + merchantId + ", 'key-dup')"))
                .hasMessageContaining("uk_shop_order_idempotency");
    }

    @Test
    void oneCheckoutAcrossTwoMerchantsSharesItsKeyAndReplaysAsAWhole() {
        long secondMerchantId = insertMerchant(SECOND_OWNER_ID);

        // 一次结算按商户拆成两张单，两张单带同一个键——V62 之前第二张会撞 uk_shop_order_idempotency
        ShopOrder first = orders.save(OrderTestFixtures.pendingOrder("202609240010", BUYER_ID, merchantId,
                List.of(line(null, null, "亚克力立牌", "标准款", "39.90", null, 1)), "key-batch", FIXED_NOW));
        ShopOrder second = orders.save(OrderTestFixtures.pendingOrder("202609240011", BUYER_ID, secondMerchantId,
                List.of(line(null, null, "金属徽章", "标准款", null, 500L, 1)), "key-batch", FIXED_NOW));

        // 回放取回一整批，按建单顺序
        assertThat(orders.findByBuyerAndIdempotencyKey(BUYER_ID, "key-batch"))
                .extracting(ShopOrder::id).containsExactly(first.id(), second.id());
        assertThat(orders.findByBuyerAndIdempotencyKey(BUYER_ID, "key-unknown")).isEmpty();
    }

    @Test
    void orderLinesSurviveProductDeletionAsSnapshots() {
        long productId = insertProduct("亚克力立牌");
        long skuId = insertSku(productId, "标准款", "39.90");

        ShopOrder saved = orders.save(OrderTestFixtures.pendingOrder("202609200004", BUYER_ID, merchantId,
                List.of(OrderLine.of(productId, skuId, "亚克力立牌", "标准款",
                        new BigDecimal("39.90"), null, 1)), "key-4", FIXED_NOW));

        // 删除商品（连带规格）：订单行必须留下，快照完整，溯源引用置空
        executeSql("DELETE FROM commerce.product_sku WHERE id = " + skuId);
        executeSql("DELETE FROM commerce.product WHERE id = " + productId);

        ShopOrder reloaded = orders.findById(saved.id()).orElseThrow();
        assertThat(reloaded.lines()).singleElement().satisfies(line -> {
            assertThat(line.productId()).isNull();
            assertThat(line.skuId()).isNull();
            assertThat(line.productTitle()).isEqualTo("亚克力立牌");
            assertThat(line.unitPriceAmount()).isEqualByComparingTo("39.90");
        });
    }

    @Test
    void anImportedUnshippedOrderCanUseTheNormalCourierShipmentFlow() {
        ShopOrder saved = orders.save(OrderTestFixtures.pendingOrder("shipment-import", BUYER_ID, merchantId,
                List.of(line(null, null, "商品", "规格", "39.90", null, 1)), "shipment-key", FIXED_NOW));
        saved.markPaid(PaymentMethod.CASH, FIXED_NOW);
        orders.save(saved);
        executeSql("UPDATE commerce.order_shipment SET delivery_method='UNKNOWN' WHERE order_id=" + saved.id());
        executeSql("UPDATE commerce.shop_order SET settlement_mode='EXTERNAL' WHERE id=" + saved.id());

        ShopOrder restored = orders.findById(saved.id()).orElseThrow();
        restored.ship("顺丰速运", "SF10001", null, FIXED_NOW.plusSeconds(60));
        orders.save(restored);
        ShopOrder shipped = orders.findById(saved.id()).orElseThrow();
        assertThat(shipped.status()).isEqualTo(OrderStatus.SHIPPED);
        assertThat(shipped.automaticSettlement()).isFalse();
        assertThat(shipped.shipment().trackingNo()).isEqualTo("SF10001");
        assertThatThrownBy(() -> executeSql("UPDATE commerce.order_shipment SET delivery_method='OFFLINE' WHERE order_id=" + saved.id()))
                .hasMessageContaining("ck_order_shipment_shipped");
    }

    @Test
    void eventsAreAppendedInOrder() {
        ShopOrder saved = orders.save(OrderTestFixtures.pendingOrder("202609200005", BUYER_ID, merchantId,
                List.of(line(null, null, "亚克力立牌", "标准款", "39.90", null, 1)), "key-5", FIXED_NOW));
        orders.appendEvent(saved.id(), null, OrderStatus.PENDING_PAYMENT, OrderActor.BUYER, BUYER_ID, null);
        saved.markPaid(PaymentMethod.CASH, FIXED_NOW);
        orders.save(saved);
        orders.appendEvent(saved.id(), OrderStatus.PENDING_PAYMENT, OrderStatus.PAID,
                OrderActor.BUYER, BUYER_ID, null);

        List<OrderPersistencePort.OrderEventRecord> events = orders.findEvents(saved.id());

        assertThat(events).hasSize(2);
        assertThat(events.get(0).from()).isNull();
        assertThat(events.get(0).to()).isEqualTo(OrderStatus.PENDING_PAYMENT);
        assertThat(events.get(1).to()).isEqualTo(OrderStatus.PAID);
        assertThat(events.get(1).actor()).isEqualTo(OrderActor.BUYER);
    }

    @Test
    void existsByOrderNoChecksPresenceAndAppendEventsPersistsBatch() {
        long secondMerchantId = insertMerchant(SECOND_OWNER_ID);
        assertThat(orders.existsByOrderNo("202609250001")).isFalse();

        ShopOrder first = orders.save(OrderTestFixtures.pendingOrder("202609250001", BUYER_ID, merchantId,
                List.of(line(null, null, "亚克力立牌", "标准款", "39.90", null, 1)), "key-evt-batch", FIXED_NOW));
        ShopOrder second = orders.save(OrderTestFixtures.pendingOrder("202609250002", BUYER_ID, secondMerchantId,
                List.of(line(null, null, "金属徽章", "标准款", "12.00", null, 1)), "key-evt-batch", FIXED_NOW));

        assertThat(orders.existsByOrderNo("202609250001")).isTrue();
        assertThat(orders.existsByOrderNo("202609250002")).isTrue();
        assertThat(orders.existsByOrderNo("202609259999")).isFalse();

        new TransactionTemplate(transactions).executeWithoutResult(status -> orders.appendEvents(List.of(
                new OrderPersistencePort.NewOrderEvent(
                        first.id(), null, OrderStatus.PENDING_PAYMENT, OrderActor.BUYER, BUYER_ID, null),
                new OrderPersistencePort.NewOrderEvent(
                        second.id(), null, OrderStatus.PENDING_PAYMENT, OrderActor.BUYER, BUYER_ID, "batch-note"))));

        assertThat(orders.findEvents(first.id())).singleElement().satisfies(event -> {
            assertThat(event.from()).isNull();
            assertThat(event.to()).isEqualTo(OrderStatus.PENDING_PAYMENT);
            assertThat(event.actor()).isEqualTo(OrderActor.BUYER);
            assertThat(event.actorId()).isEqualTo(BUYER_ID);
            assertThat(event.note()).isNull();
        });
        assertThat(orders.findEvents(second.id())).singleElement().satisfies(event -> {
            assertThat(event.from()).isNull();
            assertThat(event.to()).isEqualTo(OrderStatus.PENDING_PAYMENT);
            assertThat(event.actor()).isEqualTo(OrderActor.BUYER);
            assertThat(event.actorId()).isEqualTo(BUYER_ID);
            assertThat(event.note()).isEqualTo("batch-note");
        });
    }

    // ------------------------------------------------------------------
    // 数据库层的兜底：绕过领域层写入时，约束仍然必须拦下来
    // ------------------------------------------------------------------

    @Test
    void theShippingAndDiscountChargedAtCheckoutAreKeptWithTheOrder() {
        ShopOrder saved = orders.save(ShopOrder.create("202610200001", BUYER_ID, merchantId,
                List.of(line(null, null, "亚克力立牌", "标准款", "39.90", 400L, 2)), "key-ship", FIXED_NOW,
                OrderShipment.of(OrderTestFixtures.consignee()),
                new OrderCharges(new BigDecimal("8.00"), 80L, new BigDecimal("5.00"))));

        ShopOrder reloaded = orders.findById(saved.id()).orElseThrow();
        assertThat(reloaded.shippingAmount()).isEqualByComparingTo("8.00");
        assertThat(reloaded.shippingPoints()).isEqualTo(80L);
        assertThat(reloaded.discountAmount()).isEqualByComparingTo("5.00");
        // 79.80 − 5 + 8；积分不减
        assertThat(reloaded.totalAmount()).isEqualByComparingTo("82.80");
        assertThat(reloaded.totalPoints()).isEqualTo(880L);
    }

    @Test
    void theDatabaseRefusesShippingOutsideTheTotal() {
        // 运费是总额的一部分：不为负，也不比总额还多
        String insert = "INSERT INTO commerce.shop_order (order_no, buyer_user_id, merchant_id, status, total_amount,"
                + " total_points, shipping_amount, shipping_points) VALUES ('%s', " + BUYER_ID + ", " + merchantId
                + ", 'PENDING_PAYMENT', %s)";
        assertThatThrownBy(() -> executeSql(insert.formatted("202610200002", "8.00, 0, 9.00, 0")))
                .hasMessageContaining("ck_shop_order_shipping");
        assertThatThrownBy(() -> executeSql(insert.formatted("202610200003", "8.00, 0, -1.00, 0")))
                .hasMessageContaining("ck_shop_order_shipping");
        assertThatThrownBy(() -> executeSql(insert.formatted("202610200004", "0, 50, 0, 60")))
                .hasMessageContaining("ck_shop_order_shipping");
    }

    @Test
    void theDatabaseRefusesANegativeDiscount() {
        assertThatThrownBy(() -> executeSql("INSERT INTO commerce.shop_order (order_no, buyer_user_id, merchant_id,"
                + " status, total_amount, total_points, discount_amount) VALUES ('202610200005', " + BUYER_ID + ", "
                + merchantId + ", 'PENDING_PAYMENT', 8.00, 0, -1.00)"))
                .hasMessageContaining("ck_shop_order_discount");
    }

    @Test
    void theDatabaseRefusesAPaidOrderWithoutPaidAt() {
        assertThatThrownBy(() -> executeSql(
                "INSERT INTO commerce.shop_order (order_no, buyer_user_id, merchant_id, status)"
                        + " VALUES ('202609200006', " + BUYER_ID + ", " + merchantId + ", 'PAID')"))
                .hasMessageContaining("ck_shop_order_paid");
    }

    @Test
    void theDatabaseRefusesAPaidOrderWithoutAPaymentMethod() {
        // 退款要原路退回：付清了却说不清是怎么付的，这样的行不该存在
        assertThatThrownBy(() -> executeSql(
                "INSERT INTO commerce.shop_order (order_no, buyer_user_id, merchant_id, status, paid_at)"
                        + " VALUES ('202609200008', " + BUYER_ID + ", " + merchantId + ", 'PAID', now())"))
                .hasMessageContaining("ck_shop_order_paid_method");
    }

    @Test
    void theDatabaseRefusesALineTotalThatDoesNotMatchPriceTimesQuantity() {
        ShopOrder saved = orders.save(OrderTestFixtures.pendingOrder("202609200007", BUYER_ID, merchantId,
                List.of(line(null, null, "亚克力立牌", "标准款", "39.90", null, 1)), "key-7", FIXED_NOW));

        // 39.90 × 2 应该是 79.80，写 10.00 的账必须被拒
        assertThatThrownBy(() -> executeSql(
                "INSERT INTO commerce.order_line (order_id, product_title, sku_name,"
                        + " unit_price_amount, quantity, line_total_amount)"
                        + " VALUES (" + saved.id() + ", '亚克力立牌', '标准款', 39.90, 2, 10.00)"))
                .hasMessageContaining("ck_order_line_total_amount");
    }

    private static OrderLine line(Long productId, Long skuId, String title, String skuName,
                                  String cash, Long points, int quantity) {
        return OrderLine.of(productId, skuId, title, skuName,
                cash == null ? null : new BigDecimal(cash), points, quantity);
    }

    // ------------------------------------------------------------------
    // 发货记录（V57）
    // ------------------------------------------------------------------

    @Test
    void theShipmentRoundTripsWithTheOrderAndKeepsItsSnapshot() {
        ShopOrder saved = orders.save(OrderTestFixtures.pendingOrder("202609220010", BUYER_ID, merchantId,
                List.of(line(null, null, "亚克力立牌", "标准款", "39.90", null, 1)), "key-ship-1", FIXED_NOW));

        ShopOrder reloaded = orders.findById(saved.id()).orElseThrow();
        assertThat(reloaded.shipment().consignee().name()).isEqualTo(OrderTestFixtures.consignee().name());
        assertThat(reloaded.shipment().consignee().fullAddress())
                .isEqualTo(OrderTestFixtures.consignee().fullAddress());
        assertThat(reloaded.shipment().isShipped()).isFalse();

        reloaded.markPaid(PaymentMethod.CASH, FIXED_NOW.plusSeconds(60));
        orders.save(reloaded);
        ShopOrder paid = orders.findById(saved.id()).orElseThrow();
        paid.ship("顺丰速运", "SF1234567890", "已附赠品", FIXED_NOW.plusSeconds(120));
        orders.save(paid);

        ShopOrder shipped = orders.findById(saved.id()).orElseThrow();
        assertThat(shipped.status()).isEqualTo(OrderStatus.SHIPPED);
        assertThat(shipped.shipment().carrier()).isEqualTo("顺丰速运");
        assertThat(shipped.shipment().trackingNo()).isEqualTo("SF1234567890");
        assertThat(shipped.shipment().shippedAt()).isEqualTo(FIXED_NOW.plusSeconds(120));
        // 收货快照没有被这次更新改写
        assertThat(shipped.shipment().consignee().name()).isEqualTo(OrderTestFixtures.consignee().name());

        shipped.confirmReceipt(FIXED_NOW.plusSeconds(180));
        orders.save(shipped);
        assertThat(orders.findById(saved.id()).orElseThrow().status()).isEqualTo(OrderStatus.FULFILLED);
    }

    @Test
    void theDatabaseRejectsATrackingNumberWithoutACarrier() {
        // 领域层已经拦了，这里证的是绕过领域层的写入路径同样拦得住
        ShopOrder saved = orders.save(OrderTestFixtures.pendingOrder("202609220012", BUYER_ID, merchantId,
                List.of(line(null, null, "亚克力立牌", "标准款", "39.90", null, 1)), "key-ship-3", FIXED_NOW));

        assertThatThrownBy(() -> executeSql("UPDATE commerce.order_shipment SET tracking_no = 'SF1'"
                + " WHERE order_id = " + saved.id()))
                .hasMessageContaining("ck_order_shipment_shipped");
    }

    @Test
    void theDatabaseRejectsConfirmingBeforeShipping() {
        ShopOrder saved = orders.save(OrderTestFixtures.pendingOrder("202609220013", BUYER_ID, merchantId,
                List.of(line(null, null, "亚克力立牌", "标准款", "39.90", null, 1)), "key-ship-4", FIXED_NOW));

        assertThatThrownBy(() -> executeSql("UPDATE commerce.order_shipment SET confirmed_at = now()"
                + " WHERE order_id = " + saved.id()))
                .hasMessageContaining("ck_order_shipment_confirmed");
    }

    @Test
    void deletingAnOrderCascadesToItsShipment() {
        ShopOrder saved = orders.save(OrderTestFixtures.pendingOrder("202609220014", BUYER_ID, merchantId,
                List.of(line(null, null, "亚克力立牌", "标准款", "39.90", null, 1)), "key-ship-5", FIXED_NOW));
        assertThat(countShipmentsOf(saved.id())).isEqualTo(1);

        executeSql("DELETE FROM commerce.order_line WHERE order_id = " + saved.id());
        executeSql("DELETE FROM commerce.shop_order WHERE id = " + saved.id());

        assertThat(countShipmentsOf(saved.id())).isZero();
    }

    @Test
    void theAdminListFiltersByStatusNewestFirst() {
        ShopOrder older = orders.save(OrderTestFixtures.pendingOrder("202610030001", BUYER_ID, merchantId,
                List.of(line(null, null, "亚克力立牌", "标准款", "39.90", null, 1)), "key-a-1", FIXED_NOW));
        ShopOrder newer = orders.save(OrderTestFixtures.pendingOrder("202610030002", BUYER_ID, merchantId,
                List.of(line(null, null, "帆布包", "标准款", "59.00", null, 1)), "key-a-2", FIXED_NOW.plusSeconds(1)));
        newer.markPaid(PaymentMethod.CASH, FIXED_NOW.plusSeconds(2));
        orders.save(newer);

        // 库里可能还有别的用例留下的单：只看这两张的相对位置
        assertThat(orders.findAll(null, new PageWindow(0, 100)).content()).extracting(ShopOrder::id)
                .containsSubsequence(newer.id(), older.id());
        assertThat(orders.findAll(OrderStatus.PAID, new PageWindow(0, 100)).content()).extracting(ShopOrder::id)
                .contains(newer.id()).doesNotContain(older.id());
    }

    @Test
    void merchantScopedQueriesSeeOnlyThatMerchantsOrders() {
        ShopOrder mine = orders.save(OrderTestFixtures.pendingOrder("202609220015", BUYER_ID, merchantId,
                List.of(line(null, null, "亚克力立牌", "标准款", "39.90", null, 1)), "key-m-1", FIXED_NOW));
        mine.markPaid(PaymentMethod.CASH, FIXED_NOW);
        orders.save(mine);
        orders.save(OrderTestFixtures.pendingOrder("202609220016", BUYER_ID, merchantId,
                List.of(line(null, null, "帆布包", "标准款", "59.00", null, 1)), "key-m-2", FIXED_NOW));

        assertThat(orders.findByMerchant(merchantId, null, new PageWindow(0, 20)).content())
                .hasSize(2);
        assertThat(orders.findByMerchant(merchantId, OrderStatus.PAID, new PageWindow(0, 20)).content())
                .extracting(ShopOrder::id).containsExactly(mine.id());
        // 别家店看不到
        assertThat(orders.findByMerchant(merchantId + 9999, null, new PageWindow(0, 20)).content()).isEmpty();

        assertThat(orders.countByMerchantGroupedByStatus(merchantId))
                .containsEntry(OrderStatus.PAID, 1L)
                .containsEntry(OrderStatus.PENDING_PAYMENT, 1L);
    }

    @Test
    void saveAllNewPersistsMultiMerchantMultiLineBatchInThreeStatementsWithFullParity() {
        long secondMerchantId = insertMerchant(SECOND_OWNER_ID);
        long productId = insertProduct("亚克力立牌");
        long skuId = insertSku(productId, "标准款", "39.90");

        ShopOrder first = ShopOrder.create(
                "202610250001", BUYER_ID, merchantId,
                List.of(
                        OrderLine.of(productId, skuId, "亚克力立牌", "标准款", "https://cdn.example.com/stand.png",
                                new BigDecimal("39.90"), 400L, 2),
                        line(null, null, "纪念挂件", "迷你款", "19.90", 200L, 1)),
                "key-unnest-batch", FIXED_NOW,
                OrderShipment.of(OrderTestFixtures.consignee()),
                new OrderCharges(new BigDecimal("8.00"), 80L, new BigDecimal("5.00")));
        ShopOrder second = ShopOrder.create(
                "202610250002", BUYER_ID, secondMerchantId,
                List.of(line(null, null, "金属徽章", "限定款", null, 500L, 3)),
                "key-unnest-batch", FIXED_NOW.plusSeconds(1),
                OrderShipment.of(OrderTestFixtures.consignee()),
                OrderCharges.NONE);

        executedSql.clear();
        List<ShopOrder> saved = new TransactionTemplate(transactions)
                .execute(status -> orders.saveAllNew(List.of(first, second)));
        List<String> statements = List.copyOf(executedSql);

        assertThat(statements).hasSize(3);
        assertThat(statements.get(0).toLowerCase(Locale.ROOT)).contains("insert into commerce.shop_order");
        assertThat(statements.get(1).toLowerCase(Locale.ROOT)).contains("insert into commerce.order_line");
        assertThat(statements.get(2).toLowerCase(Locale.ROOT)).contains("insert into commerce.order_shipment");

        assertThat(saved).hasSize(2);
        ShopOrder savedFirst = saved.get(0);
        ShopOrder savedSecond = saved.get(1);
        assertThat(savedFirst.id()).isPositive();
        assertThat(savedSecond.id()).isGreaterThan(savedFirst.id());
        assertThat(savedFirst.lines()).hasSize(2).allSatisfy(l -> assertThat(l.id()).isPositive());
        assertThat(savedSecond.lines()).singleElement().satisfies(l -> assertThat(l.id()).isPositive());

        List<ShopOrder> replayed = orders.findByBuyerAndIdempotencyKey(BUYER_ID, "key-unnest-batch");
        assertThat(replayed).extracting(ShopOrder::id).containsExactly(savedFirst.id(), savedSecond.id());
        assertThat(replayed.get(0).orderNo()).isEqualTo("202610250001");
        assertThat(replayed.get(0).totalAmount()).isEqualByComparingTo("102.70");
        assertThat(replayed.get(0).totalPoints()).isEqualTo(1080L);
        assertThat(replayed.get(0).shippingAmount()).isEqualByComparingTo("8.00");
        assertThat(replayed.get(0).shippingPoints()).isEqualTo(80L);
        assertThat(replayed.get(0).discountAmount()).isEqualByComparingTo("5.00");
        assertThat(replayed.get(0).createdAt()).isEqualTo(FIXED_NOW);
        assertThat(replayed.get(0).lines()).extracting(OrderLine::id)
                .containsExactlyElementsOf(savedFirst.lines().stream().map(OrderLine::id).toList());
        assertThat(replayed.get(0).lines().get(0).imageUrl()).isEqualTo("https://cdn.example.com/stand.png");
        assertThat(replayed.get(0).lines().get(1).imageUrl()).isNull();
        assertThat(replayed.get(0).shipment().consignee()).isEqualTo(OrderTestFixtures.consignee());

        assertThat(replayed.get(1).orderNo()).isEqualTo("202610250002");
        assertThat(replayed.get(1).totalAmount()).isEqualByComparingTo("0");
        assertThat(replayed.get(1).totalPoints()).isEqualTo(1500L);
        assertThat(replayed.get(1).createdAt()).isEqualTo(FIXED_NOW.plusSeconds(1));
        assertThat(replayed.get(1).lines()).extracting(OrderLine::id)
                .containsExactlyElementsOf(savedSecond.lines().stream().map(OrderLine::id).toList());
        assertThat(replayed.get(1).shipment().consignee()).isEqualTo(OrderTestFixtures.consignee());

        // Subsequent single-order updates via save() must work seamlessly on batch-inserted rows
        ShopOrder toPay = replayed.get(0);
        toPay.markPaid(PaymentMethod.CASH, FIXED_NOW.plusSeconds(60));
        orders.save(toPay);
        ShopOrder paid = orders.findById(savedFirst.id()).orElseThrow();
        assertThat(paid.status()).isEqualTo(OrderStatus.PAID);
        assertThat(paid.paymentMethod()).isEqualTo(PaymentMethod.CASH);
    }

    @Test
    void buyerNoteRoundTripsThroughSaveAndBatchInsert() {
        long secondMerchantId = insertMerchant(SECOND_OWNER_ID, "备注测试二号店");
        ShopOrder singleSaved = orders.save(ShopOrder.create(
                "202610260001", BUYER_ID, merchantId,
                List.of(line(null, null, "亚克力立牌", "标准款", "39.90", null, 1)),
                "key-note-single", FIXED_NOW, OrderShipment.of(OrderTestFixtures.consignee()),
                OrderCharges.NONE, "请加固包装"));
        assertThat(singleSaved.buyerNote()).isEqualTo("请加固包装");
        assertThat(orders.findById(singleSaved.id()).orElseThrow().buyerNote()).isEqualTo("请加固包装");

        ShopOrder batchOne = ShopOrder.create(
                "202610260002", BUYER_ID, merchantId,
                List.of(line(null, null, "金属徽章", "标准款", "15.00", null, 1)),
                "key-note-batch", FIXED_NOW, OrderShipment.of(OrderTestFixtures.consignee()),
                OrderCharges.NONE, "周末配送");
        ShopOrder batchTwo = ShopOrder.create(
                "202610260003", BUYER_ID, secondMerchantId,
                List.of(line(null, null, "帆布包", "标准款", "49.00", null, 1)),
                "key-note-batch", FIXED_NOW.plusSeconds(1), OrderShipment.of(OrderTestFixtures.consignee()),
                OrderCharges.NONE, null);
        List<ShopOrder> batchSaved = new TransactionTemplate(transactions)
                .execute(status -> orders.saveAllNew(List.of(batchOne, batchTwo)));

        assertThat(batchSaved).extracting(ShopOrder::buyerNote).containsExactly("周末配送", null);
        List<ShopOrder> reloaded = orders.findByBuyerAndIdempotencyKey(BUYER_ID, "key-note-batch");
        assertThat(reloaded).extracting(ShopOrder::buyerNote).containsExactly("周末配送", null);
    }

    private List<String> queryIndexNames(String schema) {
        var names = new java.util.ArrayList<String>();
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT indexname FROM pg_indexes WHERE schemaname = '" + schema + "'")) {
            while (rs.next()) names.add(rs.getString(1));
            return names;
        } catch (SQLException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private int countShipmentsOf(long orderId) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("SELECT count(*) FROM commerce.order_shipment WHERE order_id = " + orderId);
            try (ResultSet rs = statement.getResultSet()) {
                rs.next();
                return rs.getInt(1);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private long insertMerchant(long ownerId) {
        return insertMerchant(ownerId, "订单测试商户 " + ownerId);
    }

    private long insertMerchant(long ownerId, String displayName) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO commerce.merchant (owner_user_id, display_name)"
                    + " VALUES (" + ownerId + ", '" + displayName.replace("'", "''") + "') RETURNING id");
            try (ResultSet rs = statement.getResultSet()) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private long insertProduct(String title) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO commerce.product (merchant_id, title, status)"
                    + " VALUES (" + merchantId + ", '" + title + "', 'DRAFT') RETURNING id");
            try (ResultSet rs = statement.getResultSet()) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private long insertSku(long productId, String name, String cash) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO commerce.product_sku (product_id, display_name, price_amount,"
                    + " stock_quantity) VALUES (" + productId + ", '" + name + "', " + cash + ", 100)"
                    + " RETURNING id");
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

    private static String bindBuyerSearchParams(String sql, long buyerUserId, String status,
                                                String pattern, int limit, long offset) {
        String statusLiteral = status == null ? "NULL" : "'" + status.replace("'", "''") + "'";
        String patternLiteral = "'" + pattern.replace("'", "''") + "'";
        return sql
                .replace(":buyerUserId", Long.toString(buyerUserId))
                .replace(":status", statusLiteral)
                .replace(":pattern", patternLiteral)
                .replace(":limit", Integer.toString(limit))
                .replace(":offset", Long.toString(offset));
    }

    private static String explainAnalyze(String sql) {
        StringBuilder plan = new StringBuilder();
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection()) {
            boolean previousAutoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.execute("SET LOCAL enable_seqscan = off");
                try (ResultSet rs = statement.executeQuery("EXPLAIN (ANALYZE, BUFFERS) " + sql)) {
                    while (rs.next()) {
                        if (!plan.isEmpty()) {
                            plan.append('\n');
                        }
                        plan.append(rs.getString(1));
                    }
                }
                connection.rollback();
                return plan.toString();
            } finally {
                connection.setAutoCommit(previousAutoCommit);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException(exception.getMessage(), exception);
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
