package com.eypasoft.euframe.user.identity.adapter.out.persistence;

import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.common.security.AuthenticatedSession;
import com.eypasoft.euframe.common.security.OpaqueCredentials;
import com.eypasoft.euframe.user.api.AccessSessionVerifier;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/**
 * 每个 HTTP 请求和每帧实时消息都要重新确认「服务端会话仍然有效」，撤销才能立即生效。
 * 此适配器实现账号模块公开的鉴权契约，在单条语句中查询会话与账号状态，
 * 并以低频节流更新个人访问令牌的最近使用时间，避免高频读流量放大数据库行锁与写开销。
 */
@Repository
public class JdbcAccessSessionVerifier implements AccessSessionVerifier {

    private static final int PERSONAL_TOKEN_LENGTH = PERSONAL_TOKEN_PREFIX.length() + 43;
    private static final Duration PERSONAL_TOKEN_TOUCH_INTERVAL = Duration.ofMinutes(5);

    /** 只取鉴权所需字段；头像、简介等展示字段由各自用例按需读取。 */
    private static final String AUTHENTICATE_SQL = """
            SELECT u.id, u.username, u.nickname, u.role, u.status, u.token_version, s.client_channel
            FROM identity.auth_session s
            JOIN identity.user_account u ON u.id = s.user_id
            WHERE s.id = :session
              AND s.user_id = :user
              AND s.revoked_at IS NULL
              AND s.expires_at > CURRENT_TIMESTAMP
              AND u.status = 1
              AND u.token_version = :version
              AND s.token_version = u.token_version
            """;

    private static final String AUTHENTICATE_PERSONAL_TOKEN_SQL = """
            SELECT t.id AS token_id, t.last_used_at,
                   u.id, u.username, u.nickname, u.role, u.status, u.token_version,
                   s.id AS session_id
            FROM identity.personal_access_token t
            JOIN identity.auth_session s ON s.id = t.session_id
            JOIN identity.user_account u ON u.id = s.user_id
            WHERE t.token_hash = :hash
              AND t.user_id = u.id
              AND t.expires_at > CURRENT_TIMESTAMP
              AND s.revoked_at IS NULL
              AND s.expires_at > CURRENT_TIMESTAMP
              AND u.status = 1
              AND s.token_version = u.token_version
            """;

    private static final String TOUCH_PERSONAL_TOKEN_SQL = """
            UPDATE identity.personal_access_token
            SET last_used_at = :now
            WHERE id = :id
              AND (last_used_at IS NULL OR last_used_at < :cutoff)
            """;

    private final AuthSessionRepository sessions;
    private final NamedParameterJdbcTemplate jdbc;

    public JdbcAccessSessionVerifier(AuthSessionRepository sessions, NamedParameterJdbcTemplate jdbc) {
        this.sessions = sessions;
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isActive(long userId, long sessionId) {
        return sessions.existsByIdAndUserIdAndRevokedAtIsNullAndExpiresAtAfter(sessionId, userId, Instant.now());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<AuthenticatedAccount> authenticate(long userId, long sessionId, long tokenVersion) {
        Map<String, Object> parameters = Map.of("session", sessionId, "user", userId, "version", tokenVersion);
        return jdbc.query(AUTHENTICATE_SQL, parameters, authenticatedSession(sessionId)).stream().findFirst();
    }

    @Override
    @Transactional
    public Optional<AuthenticatedAccount> authenticatePersonalToken(String rawToken) {
        if (rawToken == null || rawToken.length() != PERSONAL_TOKEN_LENGTH || !rawToken.startsWith(PERSONAL_TOKEN_PREFIX)) {
            return Optional.empty();
        }
        byte[] hash = OpaqueCredentials.digest(rawToken);
        record MatchedToken(long tokenId, Instant lastUsedAt, AuthenticatedAccount account) { }
        var matched = jdbc.query(AUTHENTICATE_PERSONAL_TOKEN_SQL, Map.of("hash", hash), (row, rowNumber) -> {
            Timestamp lastUsed = row.getTimestamp("last_used_at");
            long sessionId = row.getLong("session_id");
            AuthenticatedAccount account = new AuthenticatedSession(
                    new IdentityAccountView(
                            row.getLong("id"), row.getString("username"), row.getString("nickname"),
                            null, null,
                            row.getString("role"), row.getInt("status"), row.getLong("token_version"), null),
                    sessionId, true);
            return new MatchedToken(row.getLong("token_id"), lastUsed == null ? null : lastUsed.toInstant(), account);
        }).stream().findFirst();

        if (matched.isEmpty()) return Optional.empty();
        MatchedToken hit = matched.get();
        Instant now = Instant.now();
        Instant cutoff = now.minus(PERSONAL_TOKEN_TOUCH_INTERVAL);
        if (hit.lastUsedAt() == null || hit.lastUsedAt().isBefore(cutoff)) {
            jdbc.update(TOUCH_PERSONAL_TOKEN_SQL, Map.of(
                    "id", hit.tokenId(),
                    "now", Timestamp.from(now),
                    "cutoff", Timestamp.from(cutoff)));
        }
        return Optional.of(hit.account());
    }

    private static RowMapper<AuthenticatedAccount> authenticatedSession(long sessionId) {
        return (row, rowNumber) -> new AuthenticatedSession(
                new IdentityAccountView(
                        row.getLong("id"), row.getString("username"), row.getString("nickname"),
                        null, null,
                        row.getString("role"), row.getInt("status"), row.getLong("token_version"), null),
                sessionId, "NATIVE".equals(row.getString("client_channel")));
    }
}
