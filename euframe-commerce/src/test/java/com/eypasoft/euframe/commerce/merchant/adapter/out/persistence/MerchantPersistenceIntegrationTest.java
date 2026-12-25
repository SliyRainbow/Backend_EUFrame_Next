package com.eypasoft.euframe.commerce.merchant.adapter.out.persistence;

import com.eypasoft.euframe.commerce.domain.MerchantStatus;
import com.eypasoft.euframe.commerce.merchant.application.port.out.MerchantPersistencePort;
import com.eypasoft.euframe.commerce.merchant.domain.Merchant;
import com.eypasoft.euframe.commerce.merchant.domain.MerchantEvent;
import com.eypasoft.euframe.commerce.merchant.domain.NewMerchant;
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
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 店铺与平台处置记录在真实 PostgreSQL 上的持久化语义：处置在同一事务里写下新状态与处置记录、
 * 记录的 CHECK 约束（动作与前后值对得上、暂停与关店必须有原因）、后台列表的筛选与排序。
 */
class MerchantPersistenceIntegrationTest {

    private static final long OWNER_ID = 9921L;
    private static final long SECOND_OWNER_ID = 9922L;
    private static final long ADMIN_ID = 9923L;
    private static final Instant FIXED_NOW = Instant.parse("2026-10-03T12:00:00Z");

    private EntityManagerFactory entityManagerFactory;
    private PlatformTransactionManager transactions;
    private MerchantPersistencePort storage;
    private long merchantId;

    @BeforeEach
    void setUp() {
        DataSource source = PostgresIntegrationDatabase.dataSource();
        LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(source);
        factory.setPackagesToScan(MerchantEntity.class.getPackageName());
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.afterPropertiesSet();
        entityManagerFactory = factory.getObject();

        transactions = new JpaTransactionManager(entityManagerFactory);
        JpaRepositoryFactory repositories = new JpaRepositoryFactory(
                SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory));
        storage = new JpaMerchantStorageAdapter(
                transactional(repositories.getRepository(MerchantRepository.class)),
                transactional(repositories.getRepository(MerchantEventRepository.class)),
                transactional(repositories.getRepository(MerchantTierRepository.class)),
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC));

        for (long id : new long[]{OWNER_ID, SECOND_OWNER_ID, ADMIN_ID}) {
            executeSql("INSERT INTO identity.user_account (id, password, role, status, created_at,"
                    + " updated_at, username, version, token_version)"
                    + " VALUES (" + id + ", 'x', 'USER', 1, now(), now(), 'merchant_admin_probe_" + id + "', 0, 1)");
        }
        merchantId = storage.create(new NewMerchant(OWNER_ID, "周边小铺", NewMerchant.DEFAULT_TIER_CODE));
    }

    @AfterEach
    void tearDown() {
        // 处置记录随店铺级联删除；店铺引用账号（RESTRICT），所以先删店铺
        executeSql("DELETE FROM commerce.merchant WHERE owner_user_id IN (" + OWNER_ID + ", " + SECOND_OWNER_ID + ")");
        executeSql("DELETE FROM identity.user_account WHERE id IN ("
                + OWNER_ID + ", " + SECOND_OWNER_ID + ", " + ADMIN_ID + ")");
        entityManagerFactory.close();
    }

    private Merchant current() {
        return storage.findAllByIds(List.of(merchantId)).getFirst();
    }

    @Test
    void anAdministrationWritesTheNewStateAndItsRecordTogether() {
        Merchant active = current();
        storage.recordAdministration(active.withStatus(MerchantStatus.SUSPENDED), MerchantEvent.of(merchantId,
                MerchantEvent.Action.SUSPEND, "ACTIVE", "SUSPENDED", ADMIN_ID, "售卖仿冒周边"));

        assertThat(current().status()).isEqualTo(MerchantStatus.SUSPENDED);
        assertThat(storage.findEvents(merchantId)).singleElement().satisfies(event -> {
            assertThat(event.action()).isEqualTo(MerchantEvent.Action.SUSPEND);
            assertThat(event.actorUserId()).isEqualTo(ADMIN_ID);
            assertThat(event.reason()).isEqualTo("售卖仿冒周边");
            // 处置时刻由数据库记下
            assertThat(event.createdAt()).isNotNull();
        });

        // 店主改资料走另一条路：改不回平台定下的状态
        storage.save(current().withProfile("新店名", null, null));
        assertThat(current().status()).isEqualTo(MerchantStatus.SUSPENDED);
        assertThat(current().displayName()).isEqualTo("新店名");
    }

    @Test
    void theTierChangeIsStoredAndRecorded() {
        executeSql("INSERT INTO commerce.merchant_tier (code, display_name, commission_rate, \"position\")"
                + " VALUES ('IT_PREMIUM', '优选商户', 0.0300, 1) ON CONFLICT (code) DO NOTHING");
        try {
            storage.recordAdministration(current().withTier("IT_PREMIUM"), MerchantEvent.of(merchantId,
                    MerchantEvent.Action.CHANGE_TIER, "STANDARD", "IT_PREMIUM", ADMIN_ID, null));

            assertThat(current().tierCode()).isEqualTo("IT_PREMIUM");
            assertThat(storage.findTiers()).extracting(tier -> tier.code()).containsSubsequence("STANDARD", "IT_PREMIUM");
        } finally {
            executeSql("UPDATE commerce.merchant SET tier_code = 'STANDARD' WHERE id = " + merchantId);
            executeSql("DELETE FROM commerce.merchant_tier WHERE code = 'IT_PREMIUM'");
        }
    }

    @Test
    void theAdminListFiltersByStatusNewestFirst() {
        long second = storage.create(new NewMerchant(SECOND_OWNER_ID, "第二家", NewMerchant.DEFAULT_TIER_CODE));
        storage.recordAdministration(current().withStatus(MerchantStatus.SUSPENDED), MerchantEvent.of(merchantId,
                MerchantEvent.Action.SUSPEND, "ACTIVE", "SUSPENDED", ADMIN_ID, "售卖仿冒周边"));

        assertThat(storage.findAll(null, new PageWindow(0, 100)).content()).extracting(Merchant::id)
                .containsSubsequence(second, merchantId);
        assertThat(storage.findAll(MerchantStatus.SUSPENDED, new PageWindow(0, 100)).content())
                .extracting(Merchant::id).contains(merchantId).doesNotContain(second);
    }

    @Test
    void lockingReadsTheShopInsideATransaction() {
        Merchant locked = new TransactionTemplate(transactions)
                .execute(status -> storage.findByIdForUpdate(merchantId).orElseThrow());

        assertThat(locked.id()).isEqualTo(merchantId);
    }

    @Test
    void theDatabaseRefusesAnInconsistentOrUnexplainedRecord() {
        // 绕过领域层写入时，记录的自洽仍由约束守住
        assertThatThrownBy(() -> insertEvent("'SUSPEND', 'ACTIVE', 'SUSPENDED', NULL"))
                .hasMessageContaining("ck_merchant_event_reason");
        assertThatThrownBy(() -> insertEvent("'REACTIVATE', 'ACTIVE', 'SUSPENDED', NULL"))
                .hasMessageContaining("ck_merchant_event_status");
        assertThatThrownBy(() -> insertEvent("'CHANGE_TIER', 'STANDARD', 'STANDARD', NULL"))
                .hasMessageContaining("ck_merchant_event_changed");
    }

    private void insertEvent(String actionFromToReason) {
        executeSql("INSERT INTO commerce.merchant_event (merchant_id, action, from_value, to_value, reason,"
                + " actor_user_id) VALUES (" + merchantId + ", " + actionFromToReason + ", " + ADMIN_ID + ")");
    }

    @SuppressWarnings("unchecked")
    private <T> T transactional(T repository) {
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
