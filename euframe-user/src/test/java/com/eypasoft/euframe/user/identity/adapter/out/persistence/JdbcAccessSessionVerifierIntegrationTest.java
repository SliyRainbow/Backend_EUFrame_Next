package com.eypasoft.euframe.user.identity.adapter.out.persistence;

import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * 每请求/每帧的鉴权只允许一次数据库往返，且必须在同一条语句里拒绝
 * 已撤销、已过期、令牌版本不匹配和已停用的会话。
 *
 * <p>统计 {@code prepareStatement} 次数，实现一旦退回「先查会话再查账号」就会失败。
 * {@code isActive} 走 Spring Data 仓储，由会话 HTTP 集成测试覆盖，这里不重复搭 JPA。</p>
 */
class JdbcAccessSessionVerifierIntegrationTest {

    private static final long USER_ID = 9903001L;
    private static final long SESSION_ID = 9903101L;
    private static final long TOKEN_VERSION = 7L;

    private final AtomicInteger statements = new AtomicInteger();
    private JdbcTemplate jdbc;
    private JdbcAccessSessionVerifier service;

    @BeforeEach
    void setUp() {
        DataSource dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        cleanup();
        jdbc.update("""
                INSERT INTO identity.user_account(id, username, nickname, password, role, status,
                                                  created_at, updated_at, version, token_version)
                VALUES (?, 'session-probe', 'Session probe', 'x', 'USER', 1, now(), now(), 0, ?)
                """, USER_ID, TOKEN_VERSION);
        service = new JdbcAccessSessionVerifier(
                mock(AuthSessionRepository.class),
                new NamedParameterJdbcTemplate(new JdbcTemplate(countingStatements(dataSource))));
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void authenticatesAnActiveSessionWithOneStatement() {
        insertSession(SESSION_ID, TOKEN_VERSION, "now() + interval '1 hour'", null);

        Optional<AuthenticatedAccount> authenticated = service.authenticate(USER_ID, SESSION_ID, TOKEN_VERSION);

        assertThat(authenticated).isPresent();
        AuthenticatedAccount account = authenticated.orElseThrow();
        assertThat(account.getId()).isEqualTo(USER_ID);
        assertThat(account.getUsername()).isEqualTo("session-probe");
        assertThat(account.getRole()).isEqualTo("USER");
        assertThat(account.getSessionId()).isEqualTo(SESSION_ID);
        assertThat(account.getTokenVersion()).isEqualTo(TOKEN_VERSION);
        assertThat(statements.get()).as("鉴权必须只用一条语句").isEqualTo(1);
    }

    @Test
    void rejectsRevokedExpiredStaleVersionAndDisabledAccount() {
        insertSession(SESSION_ID, TOKEN_VERSION, "now() + interval '1 hour'", "now()");
        assertThat(service.authenticate(USER_ID, SESSION_ID, TOKEN_VERSION)).as("已撤销").isEmpty();

        jdbc.update("UPDATE identity.auth_session SET revoked_at = NULL, expires_at = now() - interval '1 minute'"
                + " WHERE id = ?", SESSION_ID);
        assertThat(service.authenticate(USER_ID, SESSION_ID, TOKEN_VERSION)).as("已过期").isEmpty();

        jdbc.update("UPDATE identity.auth_session SET expires_at = now() + interval '1 hour' WHERE id = ?", SESSION_ID);
        assertThat(service.authenticate(USER_ID, SESSION_ID, TOKEN_VERSION - 1)).as("令牌版本落后").isEmpty();

        jdbc.update("UPDATE identity.user_account SET status = 0 WHERE id = ?", USER_ID);
        assertThat(service.authenticate(USER_ID, SESSION_ID, TOKEN_VERSION)).as("账号已停用").isEmpty();
    }

    @Test
    void rejectsASessionThatBelongsToAnotherAccount() {
        insertSession(SESSION_ID, TOKEN_VERSION, "now() + interval '1 hour'", null);

        assertThat(service.authenticate(USER_ID + 1, SESSION_ID, TOKEN_VERSION)).isEmpty();
    }

    private void insertSession(long sessionId, long tokenVersion, String expiresAt, String revokedAt) {
        jdbc.update("""
                INSERT INTO identity.auth_session(id, user_id, family_id, refresh_selector, refresh_verifier_hash,
                                                  token_version, issued_at, expires_at, revoked_at)
                VALUES (?, ?, ?, ?, repeat('a', 64), ?, now(), %s, %s)
                """.formatted(expiresAt, revokedAt == null ? "NULL" : revokedAt),
                sessionId, USER_ID, sessionId, "selector-" + sessionId, tokenVersion);
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM identity.auth_session WHERE user_id = ?", USER_ID);
        jdbc.update("DELETE FROM identity.user_account WHERE id = ?", USER_ID);
    }

    /** 只统计语句准备次数：JdbcTemplate 每条 SQL 调一次 prepareStatement。 */
    private DataSource countingStatements(DataSource delegate) {
        return (DataSource) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    Object result = method.invoke(delegate, args);
                    if (!(result instanceof Connection connection)) return result;
                    return Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Connection.class},
                            (connectionProxy, connectionMethod, connectionArgs) -> {
                                if (connectionMethod.getName().startsWith("prepareStatement")) statements.incrementAndGet();
                                return connectionMethod.invoke(connection, connectionArgs);
                            });
                });
    }
}
