package com.eypasoft.euframe.user.identity.adapter.out.persistence;

import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.common.security.AuthenticatedSession;
import com.eypasoft.euframe.user.api.AccessSessionVerifier;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/**
 * 每个 HTTP 请求和每帧实时消息都要重新确认「服务端会话仍然有效」，撤销才能立即生效。
 * 此只读适配器实现账号模块公开的鉴权契约，在单条语句中查询会话与账号状态。
 * 不加载完整账号实体，也不读取与鉴权无关的钱包和成长信息。
 */
@Repository
public class JdbcAccessSessionVerifier implements AccessSessionVerifier {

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

    private static RowMapper<AuthenticatedAccount> authenticatedSession(long sessionId) {
        return (row, rowNumber) -> new AuthenticatedSession(
                new IdentityAccountView(
                        row.getLong("id"), row.getString("username"), row.getString("nickname"),
                        null, null,
                        row.getString("role"), row.getInt("status"), row.getLong("token_version"), null),
                sessionId, "NATIVE".equals(row.getString("client_channel")));
    }
}
