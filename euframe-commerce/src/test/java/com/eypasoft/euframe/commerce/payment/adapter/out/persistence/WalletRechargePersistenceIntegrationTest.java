package com.eypasoft.euframe.commerce.payment.adapter.out.persistence;

import com.eypasoft.euframe.commerce.payment.application.port.out.WalletRechargePersistencePort;
import com.eypasoft.euframe.commerce.payment.domain.WalletRechargeStatus;
import com.eypasoft.euframe.commerce.payment.domain.WalletRecharge;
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
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.LinkedHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 余额充值单在真实 PostgreSQL 上的持久化语义。
 *
 * <p>特意跑真库：pay_no 唯一索引与「PAID 必有 paid_at」CHECK 是数据库兜底，
 * raw_notify 是 jsonb 往返——H2 上这些都不成立。</p>
 */
class WalletRechargePersistenceIntegrationTest {

    private static final long USER_ID = 9991L;
    private static final Instant FIXED_NOW = Instant.parse("2026-09-20T12:00:00Z");

    private EntityManagerFactory entityManagerFactory;
    private WalletRechargePersistencePort recharges;

    @BeforeEach
    void setUp() {
        DataSource source = PostgresIntegrationDatabase.dataSource();
        LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(source);
        factory.setPackagesToScan(WalletRechargeEntity.class.getPackageName());
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.afterPropertiesSet();
        entityManagerFactory = factory.getObject();

        PlatformTransactionManager transactions = new JpaTransactionManager(entityManagerFactory);
        var sharedEm = SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory);
        JpaRepositoryFactory repositories = new JpaRepositoryFactory(sharedEm);
        recharges = new JpaWalletRechargeStorageAdapter(
                transactional(repositories.getRepository(WalletRechargeRepository.class), transactions));

        executeSql("INSERT INTO identity.user_account (id, password, role, status, created_at,"
                + " updated_at, username, version, token_version)"
                + " VALUES (" + USER_ID + ", 'x', 'USER', 1, now(), now(), 'recharge_probe_" + USER_ID + "', 0, 1)");
    }

    @AfterEach
    void tearDown() {
        executeSql("DELETE FROM commerce.wallet_recharge WHERE user_id = " + USER_ID);
        executeSql("DELETE FROM identity.user_account WHERE id = " + USER_ID);
        entityManagerFactory.close();
    }

    @Test
    void aRechargeRoundTripsWithItsNotifyPayload() {
        WalletRecharge saved = recharges.save(
                WalletRecharge.create("R202609200001a1b2c3d4", USER_ID, new BigDecimal("50.00")));
        assertThat(saved.id()).isPositive();

        var payload = new LinkedHashMap<String, Object>();
        payload.put("trade_status", "TRADE_SUCCESS");
        payload.put("money", "50.00");
        payload.put("param", null);
        payload.put("payurl", null);
        saved.markPaid("2026092122001400001", payload, FIXED_NOW);
        WalletRecharge reloaded = recharges.findByPayNo(recharges.save(saved).payNo()).orElseThrow();

        assertThat(reloaded.status()).isEqualTo(WalletRechargeStatus.PAID);
        assertThat(reloaded.channelTradeNo()).isEqualTo("2026092122001400001");
        assertThat(reloaded.paidAt()).isEqualTo(FIXED_NOW);
        assertThat(reloaded.rawNotify()).containsEntry("money", "50.00");
        assertThat(reloaded.rawNotify()).containsEntry("param", null).containsEntry("payurl", null);
        assertThat(reloaded.notifyCount()).isEqualTo(1);
    }

    @Test
    void theDatabaseRefusesADuplicatePayNo() {
        recharges.save(WalletRecharge.create("R202609200001dup00001", USER_ID, new BigDecimal("50.00")));

        // 绕过应用层的重试：同一个充值单号必须被数据库拒绝
        assertThatThrownBy(() -> executeSql(
                "INSERT INTO commerce.wallet_recharge (pay_no, user_id, amount)"
                        + " VALUES ('R202609200001dup00001', " + USER_ID + ", 50.00)"))
                .hasMessageContaining("uk_wallet_recharge_pay_no");
    }

    @Test
    void theDatabaseRefusesAPaidRechargeWithoutPaidAt() {
        assertThatThrownBy(() -> executeSql(
                "INSERT INTO commerce.wallet_recharge (pay_no, user_id, amount, status)"
                        + " VALUES ('R202609200001bad00002', " + USER_ID + ", 50.00, 'PAID')"))
                .hasMessageContaining("ck_wallet_recharge_paid");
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
