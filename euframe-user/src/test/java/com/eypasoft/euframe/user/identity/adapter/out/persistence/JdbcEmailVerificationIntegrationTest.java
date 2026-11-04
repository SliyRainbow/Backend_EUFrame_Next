package com.eypasoft.euframe.user.identity.adapter.out.persistence;

import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.eypasoft.euframe.user.identity.application.EmailVerificationPurpose;
import com.eypasoft.euframe.user.identity.application.port.out.EmailVerificationStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.time.Duration;

import static com.eypasoft.euframe.user.identity.application.EmailVerificationPurpose.CHANGE_EMAIL;
import static com.eypasoft.euframe.user.identity.application.EmailVerificationPurpose.REGISTER;
import static com.eypasoft.euframe.user.identity.application.EmailVerificationPurpose.RESET_PASSWORD;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 邮箱验证码在真实 PostgreSQL 上：一张码只能用一次、只认自己的用途邮箱账号；重新获取覆盖旧码；
 * 过期与错满次数都不再认；填错的次数在调用方回滚时照样留下，用掉的码在调用方回滚时恢复可用。
 */
class JdbcEmailVerificationIntegrationTest {
    private static final long USER_ID = 9_420_101L;
    private static final long OTHER_USER_ID = 9_420_102L;
    private static final String EMAIL = "verify-probe@example.test";
    private static final String RIGHT = "a".repeat(64);
    private static final String WRONG = "b".repeat(64);
    private static final Duration LIFETIME = Duration.ofMinutes(10);

    private JdbcTemplate jdbc;
    private EmailVerificationStore store;
    private TransactionTemplate transaction;

    @BeforeEach
    void setUp() {
        DataSource source = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(source);
        var manager = new DataSourceTransactionManager(source);
        ProxyFactory factory = new ProxyFactory(new JdbcEmailVerificationAdapter(new NamedParameterJdbcTemplate(source)));
        factory.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        store = (EmailVerificationStore) factory.getProxy();
        transaction = new TransactionTemplate(manager);
        cleanup();
        for (long userId : new long[]{USER_ID, OTHER_USER_ID}) {
            jdbc.update("""
                    INSERT INTO identity.user_account (id, username, password, role, status, created_at, updated_at, version, token_version)
                    VALUES (?, ?, 'integration-test', 'USER', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                    """, userId, "verify-" + userId);
        }
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void aCodeWorksOnceAndOnlyForItsOwnPurposeEmailAndAccount() {
        store.save(RESET_PASSWORD, EMAIL, USER_ID, RIGHT, LIFETIME);

        assertFalse(store.consume(CHANGE_EMAIL, EMAIL, USER_ID, RIGHT, 5));
        assertFalse(store.consume(RESET_PASSWORD, "someone@example.test", USER_ID, RIGHT, 5));
        assertFalse(store.consume(RESET_PASSWORD, EMAIL, OTHER_USER_ID, RIGHT, 5));
        assertTrue(store.consume(RESET_PASSWORD, EMAIL, USER_ID, RIGHT, 5));
        assertFalse(store.consume(RESET_PASSWORD, EMAIL, USER_ID, RIGHT, 5));
        // 用过的码不再计错
        assertEquals(-1, store.recordFailure(RESET_PASSWORD, EMAIL, USER_ID, 5));
    }

    @Test
    void askingAgainReplacesTheOldCodeAndForgetsTheMistakes() {
        store.save(REGISTER, EMAIL, null, RIGHT, LIFETIME);
        assertEquals(1, store.recordFailure(REGISTER, EMAIL, null, 5));

        store.save(REGISTER, EMAIL, null, WRONG, LIFETIME);

        assertEquals(1, rows(REGISTER));
        assertEquals(0, jdbc.queryForObject(
                "SELECT attempts FROM identity.email_verification WHERE purpose = 'REGISTER' AND email_normalized = ?", Integer.class, EMAIL));
        assertFalse(store.consume(REGISTER, EMAIL, null, RIGHT, 5));
        assertTrue(store.consume(REGISTER, EMAIL, null, WRONG, 5));
    }

    @Test
    void anExpiredCodeIsNotAccepted() {
        store.save(CHANGE_EMAIL, EMAIL, USER_ID, RIGHT, LIFETIME);
        jdbc.update("""
                UPDATE identity.email_verification
                SET created_at = CURRENT_TIMESTAMP - interval '20 minutes', expires_at = CURRENT_TIMESTAMP - interval '10 minutes'
                WHERE email_normalized = ?
                """, EMAIL);

        assertFalse(store.consume(CHANGE_EMAIL, EMAIL, USER_ID, RIGHT, 5));
        assertEquals(-1, store.recordFailure(CHANGE_EMAIL, EMAIL, USER_ID, 5));
    }

    @Test
    void mistakesAreKeptWhenTheCallerRollsBackAndStopTheCodeAtTheLimit() {
        store.save(RESET_PASSWORD, EMAIL, USER_ID, RIGHT, LIFETIME);

        for (int attempt = 1; attempt <= 5; attempt++) {
            int expected = attempt;
            transaction.executeWithoutResult(status -> {
                assertFalse(store.consume(RESET_PASSWORD, EMAIL, USER_ID, WRONG, 5));
                assertEquals(expected, store.recordFailure(RESET_PASSWORD, EMAIL, USER_ID, 5));
                status.setRollbackOnly();
            });
        }

        // 错满之后连对的码也不认，次数也不会再往上涨
        assertFalse(store.consume(RESET_PASSWORD, EMAIL, USER_ID, RIGHT, 5));
        assertEquals(5, store.recordFailure(RESET_PASSWORD, EMAIL, USER_ID, 5));
    }

    @Test
    void aCodeUsedInARolledBackTransactionCanBeUsedAgain() {
        store.save(REGISTER, EMAIL, null, RIGHT, LIFETIME);

        transaction.executeWithoutResult(status -> {
            assertTrue(store.consume(REGISTER, EMAIL, null, RIGHT, 5));
            status.setRollbackOnly();
        });

        assertTrue(store.consume(REGISTER, EMAIL, null, RIGHT, 5));
    }

    @Test
    void onlyRegistrationCodesHaveNoAccountAndAccountCodesGoWithTheAccount() {
        assertThrows(DataIntegrityViolationException.class, () -> store.save(RESET_PASSWORD, EMAIL, null, RIGHT, LIFETIME));
        assertThrows(DataIntegrityViolationException.class, () -> store.save(REGISTER, EMAIL, USER_ID, RIGHT, LIFETIME));

        store.save(CHANGE_EMAIL, EMAIL, USER_ID, RIGHT, LIFETIME);
        jdbc.update("DELETE FROM identity.user_account WHERE id = ?", USER_ID);
        assertEquals(0, rows(CHANGE_EMAIL));
    }

    @Test
    void codesLongExpiredAreClearedWhenTheNextOneIsSent() {
        store.save(REGISTER, "stale@example.test", null, RIGHT, LIFETIME);
        jdbc.update("""
                UPDATE identity.email_verification
                SET created_at = CURRENT_TIMESTAMP - interval '3 days', expires_at = CURRENT_TIMESTAMP - interval '2 days'
                WHERE email_normalized = 'stale@example.test'
                """);

        store.save(REGISTER, EMAIL, null, RIGHT, LIFETIME);

        assertEquals(0, jdbc.queryForObject(
                "SELECT count(*) FROM identity.email_verification WHERE email_normalized = 'stale@example.test'", Integer.class));
        assertEquals(1, rows(REGISTER));
    }

    private int rows(EmailVerificationPurpose purpose) {
        return jdbc.queryForObject("SELECT count(*) FROM identity.email_verification WHERE purpose = ? AND email_normalized = ?",
                Integer.class, purpose.name(), EMAIL);
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM identity.email_verification WHERE email_normalized IN (?, 'stale@example.test', 'someone@example.test')", EMAIL);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?)", USER_ID, OTHER_USER_ID);
    }
}
