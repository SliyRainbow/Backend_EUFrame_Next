package com.eypasoft.euframe.commerce.settlement.adapter.out.persistence;

import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.order.adapter.out.persistence.ShopOrderEntity;
import com.eypasoft.euframe.commerce.settlement.application.port.out.SettlementPersistencePort.PendingTotals;
import com.eypasoft.euframe.commerce.settlement.application.port.out.SettlementPersistencePort.SettledTotals;
import com.eypasoft.euframe.commerce.settlement.application.port.out.SettlementPersistencePort;
import com.eypasoft.euframe.commerce.settlement.domain.MerchantSettlement;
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

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 商户结算在真实 PostgreSQL 上的持久化语义。
 *
 * <p>特意跑真库：「一张单只结算一次」「所得 = 成交额 − 抽成」「结算过的单不能再退款」靠的是约束，
 * 「可以结算的单」要连订单、发货记录与售后单查，还要走只收已完成未结算订单的部分索引。</p>
 */
class SettlementPersistenceIntegrationTest {

    private static final long BUYER_ID = 9961L;
    private static final long OWNER_ID = 9962L;
    private static final Instant NOW = Instant.parse("2026-10-10T08:00:00Z");

    private EntityManagerFactory entityManagerFactory;
    private SettlementPersistencePort settlements;
    private long merchantId;
    private int orderSequence;

    @BeforeEach
    void setUp() {
        DataSource source = PostgresIntegrationDatabase.dataSource();
        LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(source);
        // 可结算的单按实体名连订单、发货记录与售后单：这几个包的实体都要扫进来
        factory.setPackagesToScan(MerchantSettlementEntity.class.getPackageName(),
                ShopOrderEntity.class.getPackageName(), "com.eypasoft.euframe.commerce.aftersale.adapter.out.persistence");
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.afterPropertiesSet();
        entityManagerFactory = factory.getObject();

        PlatformTransactionManager transactions = new JpaTransactionManager(entityManagerFactory);
        var sharedEm = SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory);
        JpaRepositoryFactory repositories = new JpaRepositoryFactory(sharedEm);
        settlements = new JpaSettlementStorageAdapter(
                transactional(repositories.getRepository(MerchantSettlementRepository.class), transactions));

        for (long id : new long[]{BUYER_ID, OWNER_ID}) {
            executeSql("INSERT INTO identity.user_account (id, password, role, status, created_at,"
                    + " updated_at, username, version, token_version)"
                    + " VALUES (" + id + ", 'x', 'USER', 1, now(), now(), 'settlement_probe_" + id + "', 0, 1)");
        }
        merchantId = queryLong("INSERT INTO commerce.merchant (owner_user_id, display_name)"
                + " VALUES (" + OWNER_ID + ", '结算测试商户') RETURNING id");
    }

    @AfterEach
    void tearDown() {
        String orders = "SELECT id FROM commerce.shop_order WHERE merchant_id = " + merchantId;
        executeSql("DELETE FROM commerce.merchant_settlement WHERE merchant_id = " + merchantId);
        executeSql("DELETE FROM commerce.after_sale WHERE order_id IN (" + orders + ")");
        executeSql("DELETE FROM commerce.order_shipment WHERE order_id IN (" + orders + ")");
        executeSql("DELETE FROM commerce.shop_order WHERE merchant_id = " + merchantId);
        executeSql("DELETE FROM commerce.merchant WHERE id = " + merchantId);
        executeSql("DELETE FROM identity.user_account WHERE id IN (" + BUYER_ID + ", " + OWNER_ID + ")");
        entityManagerFactory.close();
    }

    @Test
    void onlyFulfilledUnsettledOrdersPastTheirWindowWithoutAnOpenAfterSaleAreSettleable() {
        long due = insertOrder("FULFILLED", "CASH", "2026-10-01T08:00:00Z");
        long earlier = insertOrder("FULFILLED", "BALANCE", "2026-09-30T08:00:00Z");
        long notYet = insertOrder("FULFILLED", "CASH", "2026-10-09T08:00:00Z");
        long held = insertOrder("FULFILLED", "CASH", "2026-10-01T09:00:00Z");
        executeSql("INSERT INTO commerce.after_sale (order_id, type, status, reason, due_at) VALUES ("
                + held + ", 'REFUND_ONLY', 'REQUESTED', '有破损', now())");
        long settled = insertOrder("FULFILLED", "CASH", "2026-10-01T10:00:00Z");
        executeSql("UPDATE commerce.shop_order SET settled_at = now() WHERE id = " + settled);
        long closedAfterSale = insertOrder("FULFILLED", "CASH", "2026-10-01T11:00:00Z");
        executeSql("INSERT INTO commerce.after_sale (order_id, type, status, reason, closed_at) VALUES ("
                + closedAfterSale + ", 'REFUND_ONLY', 'WITHDRAWN', '不要了', now())");

        Instant receivedBefore = Instant.parse("2026-10-03T08:00:00Z");

        // 先收货的先结；还在售后期限里的、有进行中售后的、已经结算的都不在里面；撤回了的售后不挡
        assertThat(settlements.findSettleableOrderIds(receivedBefore, 10))
                .containsExactly(earlier, due, closedAfterSale)
                .doesNotContain(notYet, held, settled);
        assertThat(settlements.findSettleableOrderIds(receivedBefore, 1)).containsExactly(earlier);
    }

    @Test
    void externalOrdersAreNeitherAutoSettledNorCountedAsPendingIncome() {
        long order = insertOrder("FULFILLED", "CASH", "2026-10-01T08:00:00Z");
        executeSql("UPDATE commerce.shop_order SET settlement_mode='EXTERNAL' WHERE id=" + order);

        assertThat(settlements.findSettleableOrderIds(NOW, 20)).isEmpty();
        assertThat(settlements.pendingTotalsOf(merchantId).amount()).isEqualByComparingTo("0");
        assertThat(settlements.pendingTotalsOf(merchantId).points()).isZero();
    }

    @Test
    void aSettlementRoundTripsAndAnOrderIsSettledOnce() {
        long order = insertOrder("FULFILLED", "CASH", "2026-10-01T08:00:00Z");
        MerchantSettlement saved = settlements.save(MerchantSettlement.ofMoney(order, merchantId, PaymentMethod.CASH,
                new BigDecimal("79.80"), BigDecimal.ZERO, new BigDecimal("0.0500"), NOW));

        MerchantSettlement reloaded = settlements.findByMerchant(merchantId, new PageWindow(0, 20)).content().getFirst();
        assertThat(reloaded.id()).isEqualTo(saved.id());
        assertThat(reloaded.netAmount()).isEqualByComparingTo("75.81");
        assertThat(reloaded.commissionRate()).isEqualByComparingTo("0.05");
        assertThat(reloaded.settledAt()).isEqualTo(NOW);
        assertThatThrownBy(() -> settlements.save(MerchantSettlement.ofPoints(order, merchantId, 800L, NOW)))
                .hasMessageContaining("uk_merchant_settlement_order");
    }

    @Test
    void totalsAddUpWhatWasSettledAndWhatIsStillOnItsWay() {
        long cash = insertOrder("FULFILLED", "CASH", "2026-10-01T08:00:00Z");
        long points = insertOrder("FULFILLED", "POINTS", "2026-10-01T08:00:00Z");
        settlements.save(MerchantSettlement.ofMoney(cash, merchantId, PaymentMethod.CASH, new BigDecimal("79.80"),
                BigDecimal.ZERO, new BigDecimal("0.0500"), NOW));
        settlements.save(MerchantSettlement.ofPoints(points, merchantId, 800L, NOW));
        executeSql("UPDATE commerce.shop_order SET settled_at = now() WHERE id IN (" + cash + ", " + points + ")");
        insertOrder("SHIPPED", "BALANCE", null);
        insertOrder("PAID", "POINTS", null);
        insertOrder("PENDING_PAYMENT", null, null);

        SettledTotals settled = settlements.settledTotalsOf(merchantId);
        assertThat(settled.netAmount()).isEqualByComparingTo("75.81");
        assertThat(settled.commissionAmount()).isEqualByComparingTo("3.99");
        assertThat(settled.points()).isEqualTo(800L);
        assertThat(settled.orders()).isEqualTo(2L);

        PendingTotals pending = settlements.pendingTotalsOf(merchantId);
        assertThat(pending.amount()).isEqualByComparingTo("79.80");
        assertThat(pending.points()).isEqualTo(800L);
    }

    @Test
    void theDatabaseRefusesSettlementsThatDoNotAddUp() {
        long order = insertOrder("FULFILLED", "CASH", "2026-10-01T08:00:00Z");
        String columns = "INSERT INTO commerce.merchant_settlement (order_id, merchant_id, payment_method, gross_amount,"
                + " shipping_amount, commission_rate, commission_amount, net_amount, points, settled_at) VALUES ("
                + order + ", " + merchantId + ", ";
        // 对得上的一行能落库：商品 79.80 + 运费 8.00，只抽商品的 5%
        executeSql(columns + "'CASH', 87.80, 8.00, 0.0500, 3.99, 83.81, NULL, now())");
        executeSql("DELETE FROM commerce.merchant_settlement WHERE order_id = " + order);
        // 抽成按整笔（含运费）算：多抽了运费的 5%
        assertThatThrownBy(() -> executeSql(columns + "'CASH', 87.80, 8.00, 0.0500, 4.39, 83.41, NULL, now())"))
                .hasMessageContaining("ck_merchant_settlement_value");
        // 所得必须等于成交额减抽成
        assertThatThrownBy(() -> executeSql(columns + "'CASH', 79.80, 0.00, 0.0500, 3.99, 80.00, NULL, now())"))
                .hasMessageContaining("ck_merchant_settlement_value");
        // 运费不能占满成交额
        assertThatThrownBy(() -> executeSql(columns + "'CASH', 8.00, 8.00, 0.0500, 0.00, 8.00, NULL, now())"))
                .hasMessageContaining("ck_merchant_settlement_value");
        // 钱的单缺一项也不行（CHECK 遇到 NULL 算通过，所以逐个写了 IS NOT NULL）
        assertThatThrownBy(() -> executeSql(columns + "'CASH', 79.80, NULL, 0.0500, 3.99, 75.81, NULL, now())"))
                .hasMessageContaining("ck_merchant_settlement_value");
        assertThatThrownBy(() -> executeSql(columns + "'CASH', 79.80, 0.00, NULL, 3.99, 75.81, NULL, now())"))
                .hasMessageContaining("ck_merchant_settlement_value");
        // 积分单不带钱
        assertThatThrownBy(() -> executeSql(columns + "'POINTS', 79.80, NULL, NULL, NULL, NULL, 800, now())"))
                .hasMessageContaining("ck_merchant_settlement_value");
    }

    @Test
    void aSettledOrderCanNoLongerBeRefunded() {
        long order = insertOrder("FULFILLED", "CASH", "2026-10-01T08:00:00Z");
        executeSql("UPDATE commerce.shop_order SET settled_at = now() WHERE id = " + order);

        // 结算过的钱已经给了店铺：数据库不让它再变成已退款
        assertThatThrownBy(() -> executeSql("UPDATE commerce.shop_order SET status = 'REFUNDED' WHERE id = " + order))
                .hasMessageContaining("ck_shop_order_settled");
    }

    /** 带收货信息的单；method 为 null 是还没付款，{@code receivedAt} 不为 null 时记确认收货。 */
    private long insertOrder(String status, String method, String receivedAt) {
        String orderNo = "202610" + String.format("%06d", ++orderSequence);
        boolean paid = method != null;
        long id = queryLong("INSERT INTO commerce.shop_order (order_no, buyer_user_id, merchant_id, total_amount,"
                + " total_points, status, paid_at, payment_method) VALUES ('" + orderNo + "', " + BUYER_ID + ", "
                + merchantId + ", 79.80, 800, '" + status + "', " + (paid ? "now()" : "NULL") + ", "
                + (paid ? "'" + method + "'" : "NULL") + ") RETURNING id");
        boolean shipped = status.equals("SHIPPED") || status.equals("FULFILLED");
        executeSql("INSERT INTO commerce.order_shipment (order_id, receiver_name, receiver_phone, province, city,"
                + " detail, carrier, tracking_no, shipped_at, confirmed_at) VALUES (" + id + ", '阿绫', '13800000000',"
                + " '浙江省', '杭州市', '文三路 100 号', " + (shipped ? "'顺丰速运', 'SF1', now()" : "NULL, NULL, NULL")
                + ", " + (receivedAt == null ? "NULL" : "'" + receivedAt + "'") + ")");
        return id;
    }

    @SuppressWarnings("unchecked")
    private static <T> T transactional(T repository, PlatformTransactionManager transactions) {
        ProxyFactory proxy = new ProxyFactory(repository);
        proxy.addAdvice(new TransactionInterceptor(transactions, new AnnotationTransactionAttributeSource()));
        return (T) proxy.getProxy();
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

    private static void executeSql(String sql) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (SQLException exception) {
            throw new IllegalStateException(exception.getMessage(), exception);
        }
    }
}
