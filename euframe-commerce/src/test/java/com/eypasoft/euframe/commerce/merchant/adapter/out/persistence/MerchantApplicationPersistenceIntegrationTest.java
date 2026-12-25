package com.eypasoft.euframe.commerce.merchant.adapter.out.persistence;

import com.eypasoft.euframe.commerce.domain.MerchantApplicationStatus;
import com.eypasoft.euframe.commerce.merchant.application.port.out.MerchantApplicationPersistencePort;
import com.eypasoft.euframe.commerce.merchant.domain.MerchantApplication;
import com.eypasoft.euframe.commerce.merchant.domain.ShopProfile;
import com.eypasoft.euframe.common.model.PageResult;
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

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 入驻申请在真实 PostgreSQL 上的持久化语义。
 *
 * <p>特意跑真库而不是内存库：本用例要证的三件事——jsonb 列的往返、
 * {@code uk_merchant_application_pending} 部分唯一索引、审核留痕 CHECK 约束——
 * 在 H2 上要么不支持要么行为不同，绿灯会是假的。</p>
 */
class MerchantApplicationPersistenceIntegrationTest {

    private static final long APPLICANT_ID = 9911L;
    private static final long OTHER_APPLICANT_ID = 9912L;
    private static final long REVIEWER_ID = 9913L;
    private static final Instant FIXED_NOW = Instant.parse("2026-09-19T12:00:00Z");

    private EntityManagerFactory entityManagerFactory;
    private MerchantApplicationPersistencePort storage;

    @BeforeEach
    void setUp() {
        DataSource source = PostgresIntegrationDatabase.dataSource();
        LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(source);
        factory.setPackagesToScan(MerchantApplicationEntity.class.getPackageName());
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.afterPropertiesSet();
        entityManagerFactory = factory.getObject();

        PlatformTransactionManager transactions = new JpaTransactionManager(entityManagerFactory);
        MerchantApplicationRepository repository = new JpaRepositoryFactory(
                SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory))
                .getRepository(MerchantApplicationRepository.class);
        ProxyFactory repositoryProxy = new ProxyFactory(repository);
        repositoryProxy.addAdvice(new TransactionInterceptor(transactions,
                new AnnotationTransactionAttributeSource()));
        storage = new JpaMerchantApplicationStorageAdapter(
                (MerchantApplicationRepository) repositoryProxy.getProxy(),
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC));

        for (long id : new long[]{APPLICANT_ID, OTHER_APPLICANT_ID, REVIEWER_ID}) {
            executeSql("INSERT INTO identity.user_account (id, password, role, status, created_at,"
                    + " updated_at, username, version, token_version)"
                    + " VALUES (" + id + ", 'x', 'USER', 1, now(), now(), 'merchant_probe_" + id + "', 0, 1)");
        }
    }

    @AfterEach
    void tearDown() {
        // 顺序即依赖方向：申请引用商户、商户引用账号，两处都是 RESTRICT，反过来删就会卡住。
        executeSql("DELETE FROM commerce.merchant_application WHERE applicant_user_id IN ("
                + APPLICANT_ID + ", " + OTHER_APPLICANT_ID + ")");
        executeSql("DELETE FROM commerce.merchant WHERE owner_user_id IN ("
                + APPLICANT_ID + ", " + OTHER_APPLICANT_ID + ")");
        executeSql("DELETE FROM identity.user_account WHERE id IN ("
                + APPLICANT_ID + ", " + OTHER_APPLICANT_ID + ", " + REVIEWER_ID + ")");
        entityManagerFactory.close();
    }

    @Test
    void extraFieldsSurviveAJsonbRoundTripWithNestedValues() {
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("contact", "qq:10086");
        extra.put("licenceNumber", "91310000MA1K3");
        extra.put("shippedFrom", Map.of("province", "上海", "city", "上海市"));

        MerchantApplication saved = storage.save(
                MerchantApplication.submit(APPLICANT_ID, profile("周边小铺"), 2, extra));

        MerchantApplication reloaded = storage.findById(saved.id()).orElseThrow();
        assertThat(reloaded.extraFields())
                .containsEntry("contact", "qq:10086")
                .containsEntry("licenceNumber", "91310000MA1K3")
                .containsEntry("shippedFrom", Map.of("province", "上海", "city", "上海市"));
        assertThat(reloaded.formVersion()).isEqualTo(2);
        // 列类型必须真的是 jsonb：退化成 text 会悄悄丢掉校验与后续建 GIN 索引的可能。
        assertThat(columnType("merchant_application", "extra_fields")).isEqualTo("jsonb");
    }

    @Test
    void anApplicantCannotHoldTwoPendingApplicationsAtOnce() {
        storage.save(MerchantApplication.submit(APPLICANT_ID, profile("第一家"), 1, Map.of()));

        // 部分唯一索引是并发下的真实防线：两个请求同时通过服务层的前置检查时，由它拦住第二个。
        // 断约束名而不是异常类：本夹具手工装配，没装 Spring 的持久化异常翻译，
        // 拿到的是 Hibernate 原生异常；生产环境会被翻成 DataIntegrityViolationException
        // 再由 GlobalExceptionHandler 转成 409。约束名在两种环境下都一样，才是这条用例要锁的东西。
        assertThatThrownBy(() -> storage.save(
                MerchantApplication.submit(APPLICANT_ID, profile("第二家"), 1, Map.of())))
                .hasMessageContaining("uk_merchant_application_pending");
    }

    @Test
    void aRejectedApplicantMayApplyAgainBecauseTheIndexOnlyCoversPendingRows() {
        MerchantApplication first = storage.save(
                MerchantApplication.submit(APPLICANT_ID, profile("第一家"), 1, Map.of()));
        first.reject(REVIEWER_ID, "资料不全", FIXED_NOW);
        storage.save(first);

        MerchantApplication retry = storage.save(
                MerchantApplication.submit(APPLICANT_ID, profile("改好了再来"), 1, Map.of()));

        assertThat(retry.id()).isNotEqualTo(first.id());
        assertThat(storage.hasPendingApplication(APPLICANT_ID)).isTrue();
        assertThat(storage.findLatestByApplicant(APPLICANT_ID).orElseThrow().profile().shopName())
                .isEqualTo("改好了再来");
    }

    @Test
    void approvalPersistsTheReviewTraceAndTheCreatedMerchantLink() {
        long merchantId = insertMerchant(APPLICANT_ID, "周边小铺");
        MerchantApplication pending = storage.save(
                MerchantApplication.submit(APPLICANT_ID, profile("周边小铺"), 1, Map.of()));
        pending.approve(REVIEWER_ID, merchantId, "资料齐全", FIXED_NOW);

        storage.save(pending);

        MerchantApplication reloaded = storage.findById(pending.id()).orElseThrow();
        assertThat(reloaded.status()).isEqualTo(MerchantApplicationStatus.APPROVED);
        assertThat(reloaded.reviewerUserId()).isEqualTo(REVIEWER_ID);
        assertThat(reloaded.reviewedAt()).isEqualTo(FIXED_NOW);
        assertThat(reloaded.merchantId()).isEqualTo(merchantId);
        assertThat(storage.hasPendingApplication(APPLICANT_ID)).isFalse();
    }

    @Test
    void anApprovedApplicationPinsItsMerchantSoTheAuditTrailCannotBeBrokenByADelete() {
        long merchantId = insertMerchant(APPLICANT_ID, "周边小铺");
        MerchantApplication pending = storage.save(
                MerchantApplication.submit(APPLICANT_ID, profile("周边小铺"), 1, Map.of()));
        pending.approve(REVIEWER_ID, merchantId, "资料齐全", FIXED_NOW);
        storage.save(pending);

        // 外键刻意是 RESTRICT：若改成 SET NULL，删商户会把这行变成「已通过但没有商户」，
        // 正好违反 ck_merchant_application_merchant_link，审核档案自相矛盾。
        assertThatThrownBy(() -> executeSql("DELETE FROM commerce.merchant WHERE id = " + merchantId))
                .hasMessageContaining("fk_merchant_application_merchant");
    }

    @Test
    void theDatabaseRejectsAClosedApplicationThatCarriesNoReviewer() {
        MerchantApplication pending = storage.save(
                MerchantApplication.submit(APPLICANT_ID, profile("周边小铺"), 1, Map.of()));

        // 绕过聚合直接改库，模拟未来某条新写入路径漏了记录审核人：
        // ck_merchant_application_reviewed 必须兜住它。
        assertThatThrownBy(() -> executeSql(
                "UPDATE commerce.merchant_application SET status = 'REJECTED' WHERE id = " + pending.id()))
                .hasMessageContaining("ck_merchant_application_reviewed");
    }

    @Test
    void theReviewQueueReturnsOldestFirstAndCountsOnlyPendingRows() {
        MerchantApplication first = storage.save(
                MerchantApplication.submit(APPLICANT_ID, profile("先交的"), 1, Map.of()));
        storage.save(MerchantApplication.submit(OTHER_APPLICANT_ID, profile("后交的"), 1, Map.of()));
        first.withdraw(APPLICANT_ID);
        storage.save(first);

        PageResult<MerchantApplication> queue =
                storage.findByStatus(MerchantApplicationStatus.PENDING, new PageWindow(0, 20));

        assertThat(queue.content()).extracting(application -> application.profile().shopName())
                .containsExactly("后交的");
    }

    @Test
    void findLatestReturnsEmptyForSomebodyWhoNeverApplied() {
        assertThat(storage.findLatestByApplicant(OTHER_APPLICANT_ID)).isEqualTo(Optional.empty());
    }

    private static ShopProfile profile(String shopName) {
        return new ShopProfile(shopName, "亚克力立牌、徽章");
    }

    private long insertMerchant(long ownerUserId, String displayName) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO commerce.merchant (owner_user_id, display_name)"
                    + " VALUES (" + ownerUserId + ", '" + displayName + "') RETURNING id");
            try (ResultSet rs = statement.getResultSet()) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private String columnType(String table, String column) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT udt_name FROM information_schema.columns"
                             + " WHERE table_schema = 'commerce' AND table_name = '" + table + "'"
                             + " AND column_name = '" + column + "'")) {
            rs.next();
            return rs.getString(1);
        } catch (SQLException exception) {
            throw new IllegalStateException(exception);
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
