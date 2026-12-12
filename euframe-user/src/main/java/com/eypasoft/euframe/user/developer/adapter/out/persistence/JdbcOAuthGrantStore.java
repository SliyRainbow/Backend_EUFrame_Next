package com.eypasoft.euframe.user.developer.adapter.out.persistence;

import com.eypasoft.euframe.user.developer.application.port.in.ManageOAuthAuthorizations.AuthorizedApplication;
import com.eypasoft.euframe.user.developer.application.port.out.OAuthGrantStore;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Repository
public class JdbcOAuthGrantStore implements OAuthGrantStore {

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcOAuthGrantStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean hasUserGrant(long userId, UUID applicationId) {
        Boolean exists = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM identity.oauth_user_grant
                    WHERE user_id = :user AND application_id = :app
                )
                """, Map.of("user", userId, "app", applicationId), Boolean.class);
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public void recordConsentAndIssueCode(
            long userId,
            UUID applicationId,
            byte[] codeHash,
            String redirectUri,
            String codeChallenge,
            Instant expiresAt
    ) {
        var grantArgs = Map.of("user", userId, "app", applicationId);
        jdbc.update("""
                INSERT INTO identity.oauth_user_grant(user_id, application_id, authorized_at)
                VALUES (:user, :app, CURRENT_TIMESTAMP)
                ON CONFLICT (user_id, application_id) DO NOTHING
                """, grantArgs);

        var codeArgs = new MapSqlParameterSource("hash", codeHash)
                .addValue("app", applicationId)
                .addValue("user", userId)
                .addValue("uri", redirectUri)
                .addValue("challenge", codeChallenge)
                .addValue("expiry", Timestamp.from(expiresAt));
        jdbc.update("""
                INSERT INTO identity.oauth_authorization_code(
                    code_hash, application_id, user_id, redirect_uri, code_challenge, expires_at
                ) VALUES (:hash, :app, :user, :uri, :challenge, :expiry)
                """, codeArgs);
    }

    @Override
    public Optional<StoredAuthorizationCode> consumeCode(byte[] codeHash) {
        return jdbc.query("""
                DELETE FROM identity.oauth_authorization_code
                WHERE code_hash = :hash
                RETURNING application_id, user_id, redirect_uri, code_challenge, expires_at
                """, Map.of("hash", codeHash), (rs, row) -> new StoredAuthorizationCode(
                rs.getObject("application_id", UUID.class),
                rs.getLong("user_id"),
                rs.getString("redirect_uri"),
                rs.getString("code_challenge"),
                rs.getTimestamp("expires_at").toInstant())).stream().findFirst();
    }

    @Override
    public Optional<ActiveUserSnapshot> findActiveUserForGrant(long userId, UUID applicationId) {
        return jdbc.query("""
                SELECT u.id, COALESCE(u.token_version, 0) AS token_version
                FROM identity.user_account u
                JOIN identity.oauth_user_grant g ON g.user_id = u.id
                WHERE u.id = :user
                  AND u.status = 1
                  AND g.application_id = :app
                """, Map.of("user", userId, "app", applicationId), (rs, row) -> new ActiveUserSnapshot(
                rs.getLong("id"),
                rs.getLong("token_version"))).stream().findFirst();
    }

    @Override
    public void touchUserGrant(long userId, UUID applicationId) {
        jdbc.update("""
                UPDATE identity.oauth_user_grant
                SET last_used_at = CURRENT_TIMESTAMP
                WHERE user_id = :user AND application_id = :app
                """, Map.of("user", userId, "app", applicationId));
    }

    @Override
    public List<AuthorizedApplication> listAuthorizedApplications(long userId) {
        return jdbc.query("""
                SELECT g.application_id, a.name, u.username,
                       COALESCE(NULLIF(btrim(u.nickname), ''), u.username) AS nickname,
                       g.authorized_at, g.last_used_at
                FROM identity.oauth_user_grant g
                JOIN identity.api_application a ON a.id = g.application_id
                JOIN identity.user_account u ON u.id = a.owner_id
                WHERE g.user_id = :user
                ORDER BY g.authorized_at DESC, g.application_id
                """, Map.of("user", userId), (rs, row) -> {
            Timestamp lastUsed = rs.getTimestamp("last_used_at");
            return new AuthorizedApplication(
                    rs.getObject("application_id", UUID.class),
                    rs.getString("name"),
                    rs.getString("username"),
                    rs.getString("nickname"),
                    rs.getTimestamp("authorized_at").toInstant(),
                    lastUsed == null ? null : lastUsed.toInstant());
        });
    }

    @Override
    public boolean deleteUserGrant(long userId, UUID applicationId) {
        var args = Map.of("user", userId, "app", applicationId);
        jdbc.update("DELETE FROM identity.oauth_authorization_code WHERE user_id = :user AND application_id = :app", args);
        return jdbc.update("DELETE FROM identity.oauth_user_grant WHERE user_id = :user AND application_id = :app", args) == 1;
    }

    @Override
    public void purgeExpiredCodes(int limit) {
        jdbc.update("""
                DELETE FROM identity.oauth_authorization_code
                WHERE code_hash IN (
                    SELECT code_hash
                    FROM identity.oauth_authorization_code
                    WHERE expires_at <= CURRENT_TIMESTAMP
                    ORDER BY expires_at
                    LIMIT :limit
                    FOR UPDATE SKIP LOCKED
                )
                """, Map.of("limit", limit));
    }
}
