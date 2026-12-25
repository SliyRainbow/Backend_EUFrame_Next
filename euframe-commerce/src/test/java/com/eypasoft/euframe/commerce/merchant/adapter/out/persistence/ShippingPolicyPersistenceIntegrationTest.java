package com.eypasoft.euframe.commerce.merchant.adapter.out.persistence;

import com.eypasoft.euframe.commerce.merchant.application.port.out.ShippingPolicyPersistencePort;
import com.eypasoft.euframe.commerce.merchant.domain.ShippingPolicy;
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
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 店铺运费设置在真实 PostgreSQL 上的持久化语义：一家店一份、整份替换、一批店一次查齐，以及取值范围的 CHECK。
 */
class ShippingPolicyPersistenceIntegrationTest {

    private static final long OWNER_ID = 9981L;
    private static final long OTHER_OWNER_ID = 9982L;

    private EntityManagerFactory entityManagerFactory;
    private ShippingPolicyPersistencePort policies;
    private long merchantId;
    private long otherMerchantId;

    @BeforeEach
    void setUp() {
        DataSource source = PostgresIntegrationDatabase.dataSource();
        LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(source);
        factory.setPackagesToScan(MerchantShippingPolicyEntity.class.getPackageName());
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.afterPropertiesSet();
        entityManagerFactory = factory.getObject();

        PlatformTransactionManager transactions = new JpaTransactionManager(entityManagerFactory);
        var sharedEm = SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory);
        MerchantShippingPolicyRepository repository = new JpaRepositoryFactory(sharedEm)
                .getRepository(MerchantShippingPolicyRepository.class);
        ProxyFactory proxy = new ProxyFactory(repository);
        proxy.addAdvice(new TransactionInterceptor(transactions, new AnnotationTransactionAttributeSource()));
        policies = new JpaShippingPolicyStorageAdapter((MerchantShippingPolicyRepository) proxy.getProxy(),
                Clock.fixed(Instant.parse("2026-10-20T08:00:00Z"), ZoneOffset.UTC));

        for (long id : new long[]{OWNER_ID, OTHER_OWNER_ID}) {
            executeSql("INSERT INTO identity.user_account (id, password, role, status, created_at,"
                    + " updated_at, username, version, token_version)"
                    + " VALUES (" + id + ", 'x', 'USER', 1, now(), now(), 'shipping_probe_" + id + "', 0, 1)");
        }
        merchantId = queryLong("INSERT INTO commerce.merchant (owner_user_id, display_name)"
                + " VALUES (" + OWNER_ID + ", '运费测试商户') RETURNING id");
        otherMerchantId = queryLong("INSERT INTO commerce.merchant (owner_user_id, display_name)"
                + " VALUES (" + OTHER_OWNER_ID + ", '运费测试商户二') RETURNING id");
    }

    @AfterEach
    void tearDown() {
        String shops = merchantId + ", " + otherMerchantId;
        executeSql("DELETE FROM commerce.merchant_shipping_policy WHERE merchant_id IN (" + shops + ")");
        executeSql("DELETE FROM commerce.merchant WHERE id IN (" + shops + ")");
        executeSql("DELETE FROM identity.user_account WHERE id IN (" + OWNER_ID + ", " + OTHER_OWNER_ID + ")");
        entityManagerFactory.close();
    }

    @Test
    void aPolicyRoundTripsAndIsReplacedAsAWhole() {
        assertThat(policies.findByMerchant(merchantId)).isEmpty();

        ShippingPolicy first = new ShippingPolicy(new BigDecimal("8"), 80L, new BigDecimal("99"), 1000L);
        policies.save(merchantId, first);
        assertThat(policies.findByMerchant(merchantId)).contains(first);

        ShippingPolicy second = new ShippingPolicy(new BigDecimal("12.5"), 0L, null, null);
        policies.save(merchantId, second);
        assertThat(policies.findByMerchant(merchantId)).contains(second);
        assertThat(queryLong("SELECT count(*) FROM commerce.merchant_shipping_policy WHERE merchant_id = "
                + merchantId)).isEqualTo(1L);
    }

    @Test
    void aBatchLookupReturnsOnlyShopsThatSetShipping() {
        ShippingPolicy eight = new ShippingPolicy(new BigDecimal("8"), 0L, null, null);
        policies.save(merchantId, eight);

        assertThat(policies.findByMerchants(List.of(merchantId, otherMerchantId)))
                .containsOnlyKeys(merchantId).containsEntry(merchantId, eight);
        assertThat(policies.findByMerchants(List.of())).isEmpty();
    }

    @Test
    void theDatabaseRefusesNegativeFeesAndNonPositiveThresholds() {
        String insert = "INSERT INTO commerce.merchant_shipping_policy (merchant_id, fee_amount, fee_points,"
                + " free_over_amount, free_over_points) VALUES (" + merchantId + ", %s)";
        assertThatThrownBy(() -> executeSql(insert.formatted("-1, 0, NULL, NULL")))
                .hasMessageContaining("ck_merchant_shipping_policy_fee");
        assertThatThrownBy(() -> executeSql(insert.formatted("1000.00, 0, NULL, NULL")))
                .hasMessageContaining("ck_merchant_shipping_policy_fee");
        assertThatThrownBy(() -> executeSql(insert.formatted("8, 0, 0, NULL")))
                .hasMessageContaining("ck_merchant_shipping_policy_free");
        assertThatThrownBy(() -> executeSql(insert.formatted("8, 0, NULL, 0")))
                .hasMessageContaining("ck_merchant_shipping_policy_free");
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
