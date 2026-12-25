package com.eypasoft.euframe.commerce.payment.adapter.out.persistence;

import com.eypasoft.euframe.commerce.payment.application.port.out.PaymentAttemptPersistencePort;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttempt;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttemptStatus;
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
import java.util.LinkedHashMap;
import java.util.Map;
import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 支付尝试在真实 PostgreSQL 上的持久化语义。
 *
 * <p>特意跑真库：要证的「一单一笔成功支付」「收到钱必有流水号与到账时间」是数据库约束在兜底，
 * raw_notify 是 jsonb 往返——H2 上这些都不成立。</p>
 */
class PaymentPersistenceIntegrationTest {

    private static final long BUYER_ID = 9981L;
    private static final long OWNER_ID = 9982L;
    private static final Instant FIXED_NOW = Instant.parse("2026-09-20T12:00:00Z");

    private EntityManagerFactory entityManagerFactory;
    private PaymentAttemptPersistencePort attempts;
    private long orderId;

    @BeforeEach
    void setUp() {
        DataSource source = PostgresIntegrationDatabase.dataSource();
        LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(source);
        factory.setPackagesToScan(PaymentAttemptEntity.class.getPackageName());
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.afterPropertiesSet();
        entityManagerFactory = factory.getObject();

        PlatformTransactionManager transactions = new JpaTransactionManager(entityManagerFactory);
        var sharedEm = SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory);
        JpaRepositoryFactory repositories = new JpaRepositoryFactory(sharedEm);
        attempts = new JpaPaymentAttemptStorageAdapter(
                transactional(repositories.getRepository(PaymentAttemptRepository.class), transactions));

        for (long id : new long[]{BUYER_ID, OWNER_ID}) {
            executeSql("INSERT INTO identity.user_account (id, password, role, status, created_at,"
                    + " updated_at, username, version, token_version)"
                    + " VALUES (" + id + ", 'x', 'USER', 1, now(), now(), 'payment_probe_" + id + "', 0, 1)");
        }
        executeSql("INSERT INTO commerce.merchant (owner_user_id, display_name)"
                + " VALUES (" + OWNER_ID + ", '支付测试商户')");
        orderId = insertOrder();
    }

    @AfterEach
    void tearDown() {
        // 顺序即依赖方向：尝试引用订单、订单引用买家与商户、商户引用账号。
        executeSql("DELETE FROM commerce.payment_attempt WHERE order_id = " + orderId);
        executeSql("DELETE FROM commerce.shop_order WHERE buyer_user_id = " + BUYER_ID);
        executeSql("DELETE FROM commerce.merchant WHERE owner_user_id = " + OWNER_ID);
        executeSql("DELETE FROM identity.user_account WHERE id IN (" + BUYER_ID + ", " + OWNER_ID + ")");
        entityManagerFactory.close();
    }

    @Test
    void anAttemptRoundTripsWithItsNotifyPayload() {
        PaymentAttempt saved = attempts.save(PaymentAttempt.create("202609200001-a1b2c3d4", orderId,
                new BigDecimal("39.90")));
        assertThat(saved.id()).isPositive();

        var payload = new LinkedHashMap<String, Object>();
        payload.put("trade_status", "TRADE_SUCCESS");
        payload.put("money", "39.90");
        payload.put("param", null);
        payload.put("payurl", null);
        saved.settle("2026092122001400001", payload, FIXED_NOW);
        PaymentAttempt reloaded = attempts.findByPayNo(
                attempts.save(saved).payNo()).orElseThrow();

        assertThat(reloaded.status()).isEqualTo(PaymentAttemptStatus.PAID);
        assertThat(reloaded.channelTradeNo()).isEqualTo("2026092122001400001");
        assertThat(reloaded.paidAt()).isEqualTo(FIXED_NOW);
        // 原始报文是 jsonb：对账复盘要的就是它
        assertThat(reloaded.rawNotify()).containsEntry("trade_status", "TRADE_SUCCESS");
        assertThat(reloaded.rawNotify()).containsEntry("param", null).containsEntry("payurl", null);
        assertThat(reloaded.notifyCount()).isEqualTo(1);
    }

    @Test
    void openAndUnpaidLookupsSeeTheRightAttemptsNewestFirst() {
        PaymentAttempt closed = attempts.save(
                PaymentAttempt.create("202609200001-0000000a", orderId, new BigDecimal("39.90")));
        closed.close();
        attempts.save(closed);
        PaymentAttempt older = attempts.save(
                PaymentAttempt.create("202609200001-0000000b", orderId, new BigDecimal("39.90")));
        PaymentAttempt newer = attempts.save(
                PaymentAttempt.create("202609200001-0000000c", orderId, new BigDecimal("39.90")));

        // 每次发起都换单号，同一张单可以有几笔进行中的链接
        assertThat(attempts.findOpenByOrder(orderId)).extracting(PaymentAttempt::payNo)
                .containsExactly(newer.payNo(), older.payNo());
        // 「我已支付」要核对的还包括关掉的旧链接，按上限截断
        assertThat(attempts.findUnpaidByOrder(orderId, 10)).extracting(PaymentAttempt::payNo)
                .containsExactly(newer.payNo(), older.payNo(), closed.payNo());
        assertThat(attempts.findUnpaidByOrder(orderId, 2)).hasSize(2);

        newer.settle("t-1", null, FIXED_NOW);
        attempts.save(newer);
        assertThat(attempts.findOpenByOrder(orderId)).extracting(PaymentAttempt::payNo)
                .containsExactly(older.payNo());
        assertThat(attempts.findUnpaidByOrder(orderId, 10)).extracting(PaymentAttempt::payNo)
                .doesNotContain(newer.payNo());
    }

    @Test
    void theAdminSeesEveryLinkOfAnOrderAndTheMoneyDueForRefund() {
        PaymentAttempt settled = attempts.save(
                PaymentAttempt.create("202609200001-00000020", orderId, new BigDecimal("39.90")));
        settled.settle("t-20", null, FIXED_NOW);
        attempts.save(settled);
        PaymentAttempt late = attempts.save(
                PaymentAttempt.create("202609200001-00000021", orderId, new BigDecimal("39.90")));
        late.recordUnapplied("t-21", null, FIXED_NOW);
        attempts.save(late);

        assertThat(attempts.findByOrder(orderId)).extracting(PaymentAttempt::payNo)
                .containsExactly(late.payNo(), settled.payNo());
        assertThat(attempts.findByStatus(PaymentAttemptStatus.UNAPPLIED, new PageWindow(0, 100)).content())
                .extracting(PaymentAttempt::payNo).contains(late.payNo()).doesNotContain(settled.payNo());
    }

    @Test
    void moneyArrivingOnAClosedAttemptIsKeptAsUnapplied() {
        PaymentAttempt attempt = attempts.save(
                PaymentAttempt.create("202609200001-0000000d", orderId, new BigDecimal("39.90")));
        attempt.close();
        attempts.save(attempt);

        PaymentAttempt late = attempts.findByPayNo(attempt.payNo()).orElseThrow();
        late.recordUnapplied("t-late", Map.of("trade_status", "TRADE_SUCCESS"), FIXED_NOW);
        attempts.save(late);

        // 待退款的钱必须带着流水号与到账时间落库：退款要凭它们
        PaymentAttempt reloaded = attempts.findByPayNo(attempt.payNo()).orElseThrow();
        assertThat(reloaded.status()).isEqualTo(PaymentAttemptStatus.UNAPPLIED);
        assertThat(reloaded.channelTradeNo()).isEqualTo("t-late");
        assertThat(reloaded.paidAt()).isEqualTo(FIXED_NOW);
        assertThat(reloaded.rawNotify()).containsEntry("trade_status", "TRADE_SUCCESS");
    }

    @Test
    void theDatabaseRefusesTwoPaidAttemptsForOneOrder() {
        PaymentAttempt first = attempts.save(
                PaymentAttempt.create("202609200001-0000000e", orderId, new BigDecimal("39.90")));
        first.settle("t-1", null, FIXED_NOW);
        attempts.save(first);

        // 并发通知/重复结算撞的是同一个部分唯一索引：第二笔 PAID 必须被数据库拒绝
        assertThatThrownBy(() -> executeSql(
                "INSERT INTO commerce.payment_attempt (pay_no, order_id, amount, status, paid_at, channel_trade_no)"
                        + " VALUES ('202609200001-0000000f', " + orderId + ", 39.90, 'PAID', now(), 't-2')"))
                .hasMessageContaining("uk_payment_attempt_order_paid");
    }

    @Test
    void theDatabaseRefusesReceivedMoneyWithoutPaidAtOrTradeNo() {
        // 收到钱的两种终态都必须带到账时间与渠道流水号：退款要凭流水号
        assertThatThrownBy(() -> executeSql(
                "INSERT INTO commerce.payment_attempt (pay_no, order_id, amount, status, channel_trade_no)"
                        + " VALUES ('202609200001-00000010', " + orderId + ", 39.90, 'UNAPPLIED', 't-3')"))
                .hasMessageContaining("ck_payment_attempt_paid");
        assertThatThrownBy(() -> executeSql(
                "INSERT INTO commerce.payment_attempt (pay_no, order_id, amount, status, paid_at)"
                        + " VALUES ('202609200001-00000011', " + orderId + ", 39.90, 'PAID', now())"))
                .hasMessageContaining("ck_payment_attempt_trade_no");
    }

    private long insertOrder() {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO commerce.shop_order (order_no, buyer_user_id, merchant_id,"
                    + " total_amount) VALUES ('202609200001', " + BUYER_ID
                    + ", (SELECT id FROM commerce.merchant WHERE owner_user_id = " + OWNER_ID + "), 39.90)"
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

    private void executeSql(String sql) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (SQLException exception) {
            throw new IllegalStateException(exception.getMessage(), exception);
        }
    }
}
