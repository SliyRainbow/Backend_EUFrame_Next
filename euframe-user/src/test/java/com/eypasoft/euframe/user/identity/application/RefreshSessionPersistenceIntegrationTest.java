package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.exception.FailureReason;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.AuthSession;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.AuthSessionRepository;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.JdbcAccessSessionVerifier;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.JpaRefreshSessionAdapter;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.JpaIdentityAccountAdapter;
import com.eypasoft.euframe.user.identity.application.port.in.RefreshSessionUseCase;
import com.eypasoft.euframe.user.identity.domain.SessionChannel;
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
    private RefreshSessionUseCase service;
    private EntityManagerFactory entityManagerFactory;

    @BeforeEach
    void setUp() {
        DataSource source = PostgresIntegrationDatabase.dataSource();
        LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(source);
        factory.setPackagesToScan(AuthSession.class.getPackageName());
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.setJpaPropertyMap(java.util.Map.of("hibernate.physical_naming_strategy",
                "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy"));
        factory.afterPropertiesSet();
        entityManagerFactory = factory.getObject();
        PlatformTransactionManager transactions = new JpaTransactionManager(entityManagerFactory);
        tx = new TransactionTemplate(transactions);
        AuthSessionRepository rawRepository = new JpaRepositoryFactory(
                SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory))
                .getRepository(AuthSessionRepository.class);
        ProxyFactory repositoryProxy = new ProxyFactory(rawRepository);
        repositoryProxy.addAdvice(new TransactionInterceptor(transactions,
                new AnnotationTransactionAttributeSource()));
        repository = (AuthSessionRepository) repositoryProxy.getProxy();
        // @Transactional 只在代理上生效：裸 new 的 service 不会开事务（与
        // UserProfileTransactionIntegrationTest 相同的代理装配方式）。
        var users = new JpaRepositoryFactory(SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory))
                .getRepository(com.eypasoft.euframe.user.identity.adapter.out.persistence.UserRepository.class);
        RefreshSessionService raw = new RefreshSessionService(new JpaRefreshSessionAdapter(repository),
                new JpaIdentityAccountAdapter(users),
                (taskName, lease, task) -> false, 30);
        ProxyFactory proxyFactory = new ProxyFactory(raw);
        proxyFactory.addAdvice(new TransactionInterceptor(transactions,
                new AnnotationTransactionAttributeSource()));
        service = (RefreshSessionUseCase) proxyFactory.getProxy();
        executeSql("INSERT INTO identity.user_account (id, password, role, status, created_at,"
                + " updated_at, username, version, token_version)"
                + " VALUES (" + PROBE_USER_ID + ", 'x', 'USER', 1, now(), now(),"
                + " 'refresh_probe_" + PROBE_USER_ID + "', 0, 2)");
    }

    @AfterEach
    void tearDown() {
        executeSql("DELETE FROM identity.personal_access_token WHERE user_id IN (" + PROBE_USER_ID + ", " + (PROBE_USER_ID + 1) + ")");
        executeSql("DELETE FROM identity.auth_session WHERE user_id IN (" + PROBE_USER_ID + ", " + (PROBE_USER_ID + 1) + ")");
        executeSql("DELETE FROM identity.user_account WHERE id IN (" + PROBE_USER_ID + ", " + (PROBE_USER_ID + 1) + ")");
        entityManagerFactory.close();
    }

    @Test
    void openAndRotatePersistFullChainInsideOneFamily() {
        RefreshSessionService.IssuedSession first = service.openSession(PROBE_USER_ID, 2L);
        assertThat(first.cookieValue()).matches("[A-Za-z0-9_-]{43}\\.[A-Za-z0-9_-]{43}");

        long familyId = tx.execute(status ->
                repository.findById(first.sessionId()).orElseThrow().getFamilyId());
        RefreshSessionService.RotatedSession rotated = service.rotate(first.cookieValue());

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
        String rotatedOnce = service.rotate(first.cookieValue()).next().cookieValue();
        service.rotate(rotatedOnce);

        assertThatThrownBy(() -> service.rotate(rotatedOnce))
                .isInstanceOfSatisfying(BusinessException.class, error ->
                        assertThat(error.getReason())
                                .isEqualTo(FailureReason.REFRESH_REJECTED));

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

    @Test
    void logoutInvalidatesAccessSessionsForEveryRotatedMember() {
        var first = service.openSession(PROBE_USER_ID, 2L);
        var next = service.rotate(first.cookieValue()).next();
        var verifier = new JdbcAccessSessionVerifier(repository,
                new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(PostgresIntegrationDatabase.dataSource()));
        assertThat(verifier.isActive(PROBE_USER_ID, first.sessionId())).isTrue();
        assertThat(verifier.isActive(PROBE_USER_ID, next.sessionId())).isTrue();
        service.revokeByRefreshToken(next.cookieValue());
        assertThat(verifier.isActive(PROBE_USER_ID, first.sessionId())).isFalse();
        assertThat(verifier.isActive(PROBE_USER_ID, next.sessionId())).isFalse();
    }

    @Test
    void authenticationProjectionObservesRoleVersionAndAccountRevocationWithoutGrowthReads() {
        var session = service.openSession(PROBE_USER_ID, 2L);
        var verifier = new JdbcAccessSessionVerifier(repository,
                new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(PostgresIntegrationDatabase.dataSource()));
        // No growth or wallet rows exist for this account. Authentication needs neither.
        assertThat(verifier.authenticate(PROBE_USER_ID, session.sessionId(), 2L)).isPresent();
        assertThat(verifier.authenticate(PROBE_USER_ID + 1, session.sessionId(), 2L)).isEmpty();
        executeSql("UPDATE identity.user_account SET role='EDITOR' WHERE id=" + PROBE_USER_ID);
        assertThat(verifier.authenticate(PROBE_USER_ID, session.sessionId(), 2L).orElseThrow().getRole()).isEqualTo("EDITOR");
        executeSql("UPDATE identity.user_account SET token_version=3 WHERE id=" + PROBE_USER_ID);
        assertThat(verifier.authenticate(PROBE_USER_ID, session.sessionId(), 2L)).isEmpty();
        executeSql("UPDATE identity.user_account SET token_version=2,status=0 WHERE id=" + PROBE_USER_ID);
        assertThat(verifier.authenticate(PROBE_USER_ID, session.sessionId(), 2L)).isEmpty();
    }

    @Test
    void selectorAloneCannotLogOutAnotherSession() {
        var first = service.openSession(PROBE_USER_ID, 2L);
        service.revokeByRefreshToken(first.selector() + ".wrong-verifier");
        assertThat(new JdbcAccessSessionVerifier(repository,
                new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(PostgresIntegrationDatabase.dataSource()))
                .isActive(PROBE_USER_ID, first.sessionId())).isTrue();
    }

    @Test
    void cleanupHasItsOwnTransactionAndRemovesExpiredUnrotatedSessions() {
        var first = service.openSession(PROBE_USER_ID, 2L);
        var next = service.rotate(first.cookieValue()).next();
        executeSql("UPDATE identity.auth_session SET expires_at = now() - interval '90 days' WHERE user_id = " + PROBE_USER_ID);
        // Delete the predecessor first so the FK never nulls a live rotation link.
        assertThat(repository.deleteExpiredBatch(Instant.now().minusSeconds(3600), 1000)).isEqualTo(1);
        assertThat(repository.existsById(next.sessionId())).isTrue();
        assertThat(repository.deleteExpiredBatch(Instant.now().minusSeconds(3600), 1000)).isEqualTo(1);
        assertThat(repository.existsById(next.sessionId())).isFalse();
    }

    @Test
    void concurrentReuseAndRotationCannotLeaveAnUnrevokedSuccessor() throws Exception {
        var first = service.openSession(PROBE_USER_ID, 2L);
        var next = service.rotate(first.cookieValue()).next();
        var start = new java.util.concurrent.CountDownLatch(1);
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var rotate = pool.submit(() -> {
                start.await();
                try { service.rotate(next.cookieValue()); } catch (BusinessException rejected) { }
                return null;
            });
            var reuse = pool.submit(() -> {
                start.await();
                assertThatThrownBy(() -> service.rotate(first.cookieValue())).isInstanceOf(BusinessException.class);
                return null;
            });
            start.countDown();
            rotate.get(10, java.util.concurrent.TimeUnit.SECONDS);
            reuse.get(10, java.util.concurrent.TimeUnit.SECONDS);
        }
        assertThat(executeQuery("SELECT count(*) FROM identity.auth_session WHERE user_id = " + PROBE_USER_ID
                + " AND revoked_at IS NULL")).isZero();
    }

    @Test
    void activeSessionListingExcludesPatRotatedRevokedExpiredAndSupportsRemoteRevocation() {
        long otherUserId = PROBE_USER_ID + 1;
        executeSql("INSERT INTO identity.user_account (id, password, role, status, created_at,"
                + " updated_at, username, version, token_version)"
                + " VALUES (" + otherUserId + ", 'x', 'USER', 1, now(), now(),"
                + " 'refresh_probe_" + otherUserId + "', 0, 2)");

        var webInitial = service.openSession(PROBE_USER_ID, 2L, SessionChannel.WEB);
        var webCurrent = service.rotate(webInitial.cookieValue()).next();
        var nativeSession = service.openSession(PROBE_USER_ID, 2L, SessionChannel.NATIVE);
        var secondWeb = service.openSession(PROBE_USER_ID, 2L, SessionChannel.WEB);
        var expiredSession = service.openSession(PROBE_USER_ID, 2L, SessionChannel.WEB);
        executeSql("UPDATE identity.auth_session SET expires_at = now() - interval '1 minute' WHERE id = " + expiredSession.sessionId());
        var revokedSession = service.openSession(PROBE_USER_ID, 2L, SessionChannel.WEB);
        service.revokeByAccessSession(PROBE_USER_ID, revokedSession.sessionId());
        var patSession = service.openFixedLifetimeSession(PROBE_USER_ID, 2L, SessionChannel.NATIVE, Instant.now().plusSeconds(3600));
        executeSql("INSERT INTO identity.personal_access_token (user_id, session_id, name, token_prefix, token_hash, expires_at)"
                + " VALUES (" + PROBE_USER_ID + ", " + patSession.sessionId()
                + ", 'ci-token', 'efp_test1234', decode('" + "ab".repeat(32) + "', 'hex'), now() + interval '1 hour')");
        var foreignSession = service.openSession(otherUserId, 2L, SessionChannel.WEB);

        var listed = service.listActiveSessions(PROBE_USER_ID, webCurrent.sessionId());
        assertThat(listed).extracting(RefreshSessionUseCase.ActiveSession::id)
                .containsExactlyInAnyOrder(webCurrent.sessionId(), nativeSession.sessionId(), secondWeb.sessionId());
        assertThat(listed).filteredOn(RefreshSessionUseCase.ActiveSession::current)
                .singleElement().extracting(RefreshSessionUseCase.ActiveSession::id).isEqualTo(webCurrent.sessionId());

        // Cross-user and PAT session revocations are rejected with 404.
        assertThatThrownBy(() -> service.revokeUserSession(PROBE_USER_ID, foreignSession.sessionId()))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(404));
        assertThatThrownBy(() -> service.revokeUserSession(PROBE_USER_ID, patSession.sessionId()))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(404));

        var verifier = new JdbcAccessSessionVerifier(repository,
                new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(PostgresIntegrationDatabase.dataSource()));

        // Single-session revocation immediately invalidates that session via JdbcAccessSessionVerifier.
        service.revokeUserSession(PROBE_USER_ID, secondWeb.sessionId());
        assertThat(verifier.authenticate(PROBE_USER_ID, secondWeb.sessionId(), 2L)).isEmpty();
        assertThat(verifier.isActive(PROBE_USER_ID, secondWeb.sessionId())).isFalse();
        assertThat(verifier.isActive(PROBE_USER_ID, webCurrent.sessionId())).isTrue();
        assertThat(verifier.isActive(PROBE_USER_ID, nativeSession.sessionId())).isTrue();

        // Revoking other sessions invalidates remaining other interactive sessions while preserving current and PAT.
        service.revokeOtherSessions(PROBE_USER_ID, webCurrent.sessionId());
        assertThat(verifier.authenticate(PROBE_USER_ID, nativeSession.sessionId(), 2L)).isEmpty();
        assertThat(verifier.authenticate(PROBE_USER_ID, webCurrent.sessionId(), 2L)).isPresent();
        assertThat(verifier.isActive(PROBE_USER_ID, patSession.sessionId())).isTrue();
        assertThat(verifier.isActive(otherUserId, foreignSession.sessionId())).isTrue();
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
