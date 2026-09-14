package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.AuthSession;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.AuthSessionRepository;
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
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * B6 刷新会话在真实 PostgreSQL 上的持久化语义：轮换链、家族撤销、
 * CHECK 约束拦截非法状态。repository 是 JpaRepositoryFactory 生成的真实
 * Spring Data 代理（含 @Lock 悲观锁与 @Modifying 更新），与生产同一套机制。
 */
class RefreshSessionPersistenceIntegrationTest {

    private static final long PROBE_USER_ID = 9901L;

    private AuthSessionRepository repository;
    private TransactionTemplate tx;
    private RefreshSessionService service;
    private EntityManagerFactory entityManagerFactory;

    @BeforeEach
    void setUp() {
        DataSource source = PostgresIntegrationDatabase.dataSource();
        LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(source);
        factory.setPackagesToScan(AuthSession.class.getPackageName());
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.afterPropertiesSet();
        entityManagerFactory = factory.getObject();
        PlatformTransactionManager transactions = new JpaTransactionManager(entityManagerFactory);
        tx = new TransactionTemplate(transactions);
        repository = new JpaRepositoryFactory(
                SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory))
                .getRepository(AuthSessionRepository.class);
        // @Transactional 只在代理上生效：裸 new 的 service 不会开事务（与
        // UserProfileTransactionIntegrationTest 相同的代理装配方式）。
        RefreshSessionService raw = new RefreshSessionService(repository,
                (taskName, lease, task) -> false, 30);
        ProxyFactory proxyFactory = new ProxyFactory(raw);
        proxyFactory.addAdvice(new TransactionInterceptor(transactions,
                new AnnotationTransactionAttributeSource()));
        service = (RefreshSessionService) proxyFactory.getProxy();
        executeSql("INSERT INTO identity.user_account (id, password, role, status, created_at,"
                + " updated_at, username, version, token_version)"
                + " VALUES (" + PROBE_USER_ID + ", 'x', 'USER', 1, now(), now(),"
                + " 'refresh_probe_" + PROBE_USER_ID + "', 0, 0)");
    }

    @AfterEach
    void tearDown() {
        executeSql("DELETE FROM identity.auth_session WHERE user_id = " + PROBE_USER_ID);
        executeSql("DELETE FROM identity.user_account WHERE id = " + PROBE_USER_ID);
        entityManagerFactory.close();
    }

    @Test
    void openAndRotatePersistFullChainInsideOneFamily() {
        RefreshSessionService.IssuedSession first = service.openSession(PROBE_USER_ID, 2L);
        assertThat(first.cookieValue()).matches("[A-Za-z0-9_-]{43}\\.[A-Za-z0-9_-]{43}");

        long familyId = tx.execute(status ->
                repository.findById(first.sessionId()).orElseThrow().getFamilyId());
        RefreshSessionService.RotatedSession rotated = service.rotate(first.cookieValue(), 2L);

        assertThat(rotated.userId()).isEqualTo(PROBE_USER_ID);
        AuthSession oldRow = tx.execute(status -> repository.findById(first.sessionId()).orElseThrow());
        AuthSession newRow = tx.execute(status ->
                repository.findById(rotated.next().sessionId()).orElseThrow());
        assertThat(oldRow.getRotatedAt()).isNotNull();
        assertThat(oldRow.getReplacedById()).isEqualTo(rotated.next().sessionId());
        assertThat(newRow.getFamilyId()).isEqualTo(familyId);
        assertThat(newRow.getExpiresAt()).isAfter(Instant.now());
        assertThat(oldRow.getRefreshVerifierHash()).matches("[0-9a-f]{64}");
        assertThat(newRow.getRefreshVerifierHash()).matches("[0-9a-f]{64}");
    }

    @Test
    void reuseOfAlreadyRotatedTokenRevokesEveryFamilyMember() {
        RefreshSessionService.IssuedSession first = service.openSession(PROBE_USER_ID, 2L);
        long familyId = tx.execute(status ->
                repository.findById(first.sessionId()).orElseThrow().getFamilyId());
        String rotatedOnce = service.rotate(first.cookieValue(), 2L).next().cookieValue();
        service.rotate(rotatedOnce, 2L);

        assertThatThrownBy(() -> service.rotate(rotatedOnce, 2L))
                .isInstanceOfSatisfying(BusinessException.class, error ->
                        assertThat(error.getCode())
                                .isEqualTo(RefreshSessionService.REFRESH_REJECTED_CODE));

        Long openRows = executeQuery(
                "SELECT count(*) FROM identity.auth_session WHERE family_id = " + familyId
                        + " AND revoked_at IS NULL");
        assertThat(openRows).isZero();
    }

    @Test
    void expiredFamilyMembersAreSkippedNotViolatedByFamilyRevocation() {
        RefreshSessionService.IssuedSession first = service.openSession(PROBE_USER_ID, 2L);
        long familyId = tx.execute(status ->
                repository.findById(first.sessionId()).orElseThrow().getFamilyId());
        // 族内一行已自然过期（ck_auth_session_revocation 禁止对它写 revoked_at）。
        executeSql("UPDATE identity.auth_session SET expires_at = now() - interval '1 hour'"
                + " WHERE id = " + first.sessionId());

        // 过期成员存在时，其余成员的撤销仍应成功而不是撞 CHECK。
        service.revokeByRefreshToken(first.cookieValue());

        Long aliveRows = executeQuery(
                "SELECT count(*) FROM identity.auth_session WHERE family_id = " + familyId
                        + " AND revoked_at IS NULL AND expires_at > now()");
        assertThat(aliveRows).isZero();
    }

    @Test
    void databaseRejectsRotationStateWithoutReplacementRow() {
        AuthSession row = new AuthSession();
        row.setUserId(PROBE_USER_ID);
        row.setFamilyId(1L);
        row.setRefreshSelector("constraint-probe");
        row.setRefreshVerifierHash("ab");
        row.setTokenVersion(0L);
        row.setIssuedAt(Instant.now());
        row.setExpiresAt(Instant.now().plusSeconds(3600));
        row.setRotatedAt(Instant.now()); // rotated_at 有值但 replaced_by_id 为空 → CHECK 拒绝

        assertThatThrownBy(() -> tx.execute(status -> {
            repository.save(row);
            repository.save(row); // flush 触发约束
            return null;
            // 本测试未挂 Spring 异常转译层，约束违反以 Hibernate 原生类型抛出；
            // 生产路径（Spring Data 代理）会转译为 DataIntegrityViolationException。
        })).isInstanceOf(org.hibernate.exception.ConstraintViolationException.class)
                .hasMessageContaining("ck_auth_session_rotation");
    }

    private static void executeSql(String sql) {
        DataSource source = PostgresIntegrationDatabase.dataSource();
        try (Connection connection = source.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (SQLException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static Long executeQuery(String sql) {
        DataSource source = PostgresIntegrationDatabase.dataSource();
        try (Connection connection = source.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
            statement.getResultSet().next();
            return statement.getResultSet().getLong(1);
        } catch (SQLException exception) {
            throw new IllegalStateException(exception);
        }
    }

}
