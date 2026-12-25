package com.eypasoft.euframe.user.developer.adapter.out.persistence;

import com.eypasoft.euframe.user.developer.application.port.in.ManagePersonalAccessTokens.PersonalToken;
import com.eypasoft.euframe.user.developer.application.port.out.PersonalAccessTokenStore;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class JdbcPersonalAccessTokenStore implements PersonalAccessTokenStore {

    private static final RowMapper<PersonalToken> PERSONAL_TOKEN = (rs, row) -> {
        Timestamp lastUsed = rs.getTimestamp("last_used_at");
        return new PersonalToken(
                Long.toString(rs.getLong("id")),
                rs.getString("name"),
                rs.getString("token_prefix"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("expires_at").toInstant(),
                lastUsed == null ? null : lastUsed.toInstant());
    };

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcPersonalAccessTokenStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<PersonalToken> listActive(long userId) {
        return jdbc.query("""
                SELECT t.id, t.name, t.token_prefix, t.created_at, t.expires_at, t.last_used_at
                FROM identity.personal_access_token t
                JOIN identity.auth_session s ON s.id = t.session_id
                WHERE t.user_id = :user
                  AND t.expires_at > CURRENT_TIMESTAMP
                  AND s.revoked_at IS NULL
                  AND s.expires_at > CURRENT_TIMESTAMP
                ORDER BY t.created_at DESC, t.id DESC
                """, Map.of("user", userId), PERSONAL_TOKEN);
    }

    @Override
    public Optional<ActiveOwner> lockActiveOwnerAndCountTokens(long userId) {
        var users = jdbc.query("""
                SELECT id, COALESCE(token_version, 0) AS token_version
                FROM identity.user_account
                WHERE id = :user AND status = 1
                FOR UPDATE
                """, Map.of("user", userId), (rs, row) -> Map.entry(rs.getLong("id"), rs.getLong("token_version")));
        if (users.isEmpty()) return Optional.empty();
        Integer count = jdbc.queryForObject("""
                SELECT count(*)
                FROM identity.personal_access_token t
                JOIN identity.auth_session s ON s.id = t.session_id
                WHERE t.user_id = :user
                  AND t.expires_at > CURRENT_TIMESTAMP
                  AND s.revoked_at IS NULL
                """, Map.of("user", userId), Integer.class);
        var owner = users.getFirst();
        return Optional.of(new ActiveOwner(owner.getKey(), owner.getValue(), count == null ? 0 : count));
    }

    @Override
    public PersonalToken insert(
            long userId,
            long sessionId,
            String name,
            String tokenPrefix,
            byte[] tokenHash,
            Instant expiresAt
    ) {
        var args = new MapSqlParameterSource("user", userId)
                .addValue("session", sessionId)
                .addValue("name", name)
                .addValue("prefix", tokenPrefix)
                .addValue("hash", tokenHash)
                .addValue("expiry", Timestamp.from(expiresAt));
        return jdbc.queryForObject("""
                INSERT INTO identity.personal_access_token(
                    user_id, session_id, name, token_prefix, token_hash, expires_at
                ) VALUES (:user, :session, :name, :prefix, :hash, :expiry)
                RETURNING id, name, token_prefix, created_at, expires_at, last_used_at
                """, args, PERSONAL_TOKEN);
    }

    @Override
    public Optional<Long> deleteAndReturnSessionId(long userId, long tokenId) {
        return jdbc.queryForList("""
                DELETE FROM identity.personal_access_token
                WHERE id = :id AND user_id = :user
                RETURNING session_id
                """, Map.of("id", tokenId, "user", userId), Long.class).stream().findFirst();
    }

    @Override
    public void purgeExpired(int limit) {
        jdbc.update("""
                WITH expired AS (
                    SELECT id, session_id
                    FROM identity.personal_access_token
                    WHERE expires_at <= CURRENT_TIMESTAMP
                    ORDER BY expires_at, id
                    LIMIT :limit
                    FOR UPDATE SKIP LOCKED
                ), deleted_tokens AS (
                    DELETE FROM identity.personal_access_token t
                    USING expired e
                    WHERE t.id = e.id
                    RETURNING e.session_id
                )
                DELETE FROM identity.auth_session s
                USING deleted_tokens d
                WHERE s.id = d.session_id
                """, Map.of("limit", limit));
    }
}
