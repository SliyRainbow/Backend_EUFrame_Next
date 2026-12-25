package com.eypasoft.euframe.commerce.merchant.adapter.out.persistence;

import com.eypasoft.euframe.commerce.merchant.application.port.out.SpendDiscountPersistencePort;
import com.eypasoft.euframe.commerce.merchant.domain.SpendDiscount;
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
import java.util.List;
import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 店铺满减在真实 PostgreSQL 上的持久化语义：表头与档位一起整份替换（同一门槛换减额不撞主键、旧档位不残留）、
 * 一批店一次查齐、撤掉时档位随外键清掉，以及档位金额与活动起止的 CHECK。
 */
class SpendDiscountPersistenceIntegrationTest {

    private static final long OWNER_ID = 9993L;
    private static final long OTHER_OWNER_ID = 9994L;
    private static final Instant NOW = Instant.parse("2026-10-20T08:00:00Z");

    private EntityManagerFactory entityManagerFactory;
    private SpendDiscountPersistencePort discounts;
    private long merchantId;
    private long otherMerchantId;

    @BeforeEach
    void setUp() {
        DataSource source = PostgresIntegrationDatabase.dataSource();
        LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(source);
        factory.setPackagesToScan(SpendDiscountEntity.class.getPackageName());
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.afterPropertiesSet();
        entityManagerFactory = factory.getObject();

        PlatformTransactionManager transactions = new JpaTransactionManager(entityManagerFactory);
        var sharedEm = SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory);
        JpaRepositoryFactory repositories = new JpaRepositoryFactory(sharedEm);
        discounts = new JpaSpendDiscountStorageAdapter(
                transactional(repositories.getRepository(SpendDiscountRepository.class), transactions),
                transactional(repositories.getRepository(SpendDiscountTierRepository.class), transactions),
                Clock.fixed(NOW, ZoneOffset.UTC));

        for (long id : new long[]{OWNER_ID, OTHER_OWNER_ID}) {
            executeSql("INSERT INTO identity.user_account (id, password, role, status, created_at,"
                    + " updated_at, username, version, token_version)"
                    + " VALUES (" + id + ", 'x', 'USER', 1, now(), now(), 'discount_probe_" + id + "', 0, 1)");
        }
        merchantId = queryLong("INSERT INTO commerce.merchant (owner_user_id, display_name)"
                + " VALUES (" + OWNER_ID + ", '满减测试商户') RETURNING id");
        otherMerchantId = queryLong("INSERT INTO commerce.merchant (owner_user_id, display_name)"
                + " VALUES (" + OTHER_OWNER_ID + ", '满减测试商户二') RETURNING id");
    }

    @AfterEach
    void tearDown() {
        String shops = merchantId + ", " + otherMerchantId;
        // 档位随表头级联删除
        executeSql("DELETE FROM commerce.spend_discount WHERE merchant_id IN (" + shops + ")");
        executeSql("DELETE FROM commerce.merchant WHERE id IN (" + shops + ")");
        executeSql("DELETE FROM identity.user_account WHERE id IN (" + OWNER_ID + ", " + OTHER_OWNER_ID + ")");
        entityManagerFactory.close();
    }

    @Test
    void aCampaignRoundTripsWithItsTiersInOrder() {
        SpendDiscount discount = new SpendDiscount(List.of(tier("200", "40"), tier("50", "5"), tier("100", "15")),
                NOW, NOW.plus(Duration.ofDays(7)));

        discounts.save(merchantId, discount);

        assertThat(discounts.findByMerchant(merchantId)).contains(discount);
    }

    @Test
    void savingAgainReplacesEveryTier() {
        discounts.save(merchantId, new SpendDiscount(List.of(tier("50", "5"), tier("100", "15"), tier("200", "40")),
                null, null));
        SpendDiscount replaced = new SpendDiscount(List.of(tier("100", "12")), null, NOW.plusSeconds(3600));

        discounts.save(merchantId, replaced);

        // 同一门槛（100）换了减额也不撞主键；多出来的旧档位不残留
        assertThat(discounts.findByMerchant(merchantId)).contains(replaced);
        assertThat(queryLong("SELECT count(*) FROM commerce.spend_discount_tier WHERE merchant_id = " + merchantId))
                .isEqualTo(1L);
    }

    @Test
    void aBatchLookupReturnsOnlyShopsWithACampaign() {
        SpendDiscount discount = new SpendDiscount(List.of(tier("99", "10")), null, null);
        discounts.save(merchantId, discount);

        assertThat(discounts.findByMerchants(List.of(merchantId, otherMerchantId)))
                .containsOnlyKeys(merchantId).containsEntry(merchantId, discount);
        assertThat(discounts.findByMerchants(List.of())).isEmpty();
    }

    @Test
    void withdrawingTheCampaignTakesItsTiersWithIt() {
        discounts.save(merchantId, new SpendDiscount(List.of(tier("50", "5"), tier("100", "15")), null, null));

        discounts.deleteByMerchant(merchantId);
        // 没设过的店撤一次也不报错
        discounts.deleteByMerchant(otherMerchantId);

        assertThat(discounts.findByMerchant(merchantId)).isEmpty();
        assertThat(queryLong("SELECT count(*) FROM commerce.spend_discount_tier WHERE merchant_id = " + merchantId))
                .isZero();
    }

    @Test
    void aHeaderLeftWithoutTiersReadsAsNoCampaign() {
        // 档位与表头同一事务写入；只剩表头只可能是手工改库——当作没设，而不是让这家店结算不了
        executeSql("INSERT INTO commerce.spend_discount (merchant_id) VALUES (" + merchantId + ")");

        assertThat(discounts.findByMerchant(merchantId)).isEmpty();
    }

    @Test
    void theDatabaseRefusesTiersThatTakeOffTooMuchAndBackwardWindows() {
        executeSql("INSERT INTO commerce.spend_discount (merchant_id) VALUES (" + merchantId + ")");
        String insert = "INSERT INTO commerce.spend_discount_tier (merchant_id, threshold_amount, discount_amount)"
                + " VALUES (" + merchantId + ", %s)";
        assertThatThrownBy(() -> executeSql(insert.formatted("50, 50")))
                .hasMessageContaining("ck_spend_discount_tier_amount");
        assertThatThrownBy(() -> executeSql(insert.formatted("50, 0")))
                .hasMessageContaining("ck_spend_discount_tier_amount");
        assertThatThrownBy(() -> executeSql("UPDATE commerce.spend_discount SET starts_at = now(),"
                + " ends_at = now() - interval '1 hour' WHERE merchant_id = " + merchantId))
                .hasMessageContaining("ck_spend_discount_window");
    }

    private static SpendDiscount.Tier tier(String threshold, String discount) {
        return new SpendDiscount.Tier(new BigDecimal(threshold), new BigDecimal(discount));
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
