package com.eypasoft.euframe.user.developer.adapter.out.persistence;

import com.eypasoft.euframe.user.developer.application.port.in.ManageDeveloperApplications.Application;
import com.eypasoft.euframe.user.developer.application.port.out.DeveloperApplicationStore;
import org.springframework.jdbc.core.RowMapper;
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
public class JdbcDeveloperApplicationStore implements DeveloperApplicationStore {
    private static final RowMapper<Application> APPLICATION = (rs, row) -> new Application(
            rs.getObject("id", UUID.class), rs.getString("name"), rs.getTimestamp("created_at").toInstant());
    private final NamedParameterJdbcTemplate jdbc;

    public JdbcDeveloperApplicationStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Application> list(long ownerId) {
        return jdbc.query("""
                SELECT id, name, created_at FROM identity.api_application WHERE owner_id = :owner
                ORDER BY created_at, id
                """, Map.of("owner", ownerId), APPLICATION);
    }

    @Override
    public Optional<Application> register(long ownerId, UUID clientId, String name, byte[] secretHash, int maximum) {
        var args = new MapSqlParameterSource("owner", ownerId).addValue("id", clientId)
                .addValue("name", name).addValue("hash", secretHash).addValue("maximum", maximum);
        // Serialize registrations for one owner, including the first application.
        jdbc.queryForObject("SELECT id FROM identity.user_account WHERE id = :owner AND status = 1 FOR UPDATE", args, Long.class);
        return jdbc.query("""
                INSERT INTO identity.api_application(id, owner_id, name, secret_hash)
                SELECT :id, :owner, :name, :hash WHERE
                    (SELECT count(*) FROM identity.api_application WHERE owner_id = :owner) < :maximum
                RETURNING id, name, created_at
                """, args, APPLICATION).stream().findFirst();
    }

    @Override
    public boolean rotate(long ownerId, UUID clientId, byte[] newSecretHash) {
        var args = Map.of("owner", ownerId, "id", clientId, "hash", newSecretHash);
        if (jdbc.update("UPDATE identity.api_application SET secret_hash = :hash WHERE id = :id AND owner_id = :owner", args) != 1) {
            return false;
        }
        jdbc.update("DELETE FROM identity.api_access_token WHERE application_id = :id", args);
        return true;
    }

    @Override
    public boolean delete(long ownerId, UUID clientId) {
        return jdbc.update("DELETE FROM identity.api_application WHERE id = :id AND owner_id = :owner",
                Map.of("id", clientId, "owner", ownerId)) == 1;
    }

    @Override
    public boolean issue(UUID clientId, byte[] secretHash, byte[] accessHash, Instant expiresAt) {
        var args = new MapSqlParameterSource("id", clientId).addValue("secret", secretHash)
                .addValue("token", accessHash).addValue("expiry", Timestamp.from(expiresAt));
        if (!authenticateClient(args)) return false;
        jdbc.update("INSERT INTO identity.api_access_token(token_hash, application_id, expires_at) VALUES (:token, :id, :expiry)", args);
        return true;
    }

    @Override
    public Optional<UUID> identify(byte[] accessHash) {
        return jdbc.query("""
                SELECT a.id FROM identity.api_access_token t
                JOIN identity.api_application a ON a.id = t.application_id
                JOIN identity.user_account u ON u.id = a.owner_id
                WHERE t.token_hash = :token AND t.expires_at > CURRENT_TIMESTAMP AND u.status = 1
                """, Map.of("token", accessHash), (rs, row) -> rs.getObject("id", UUID.class)).stream().findFirst();
    }

    @Override
    public boolean revoke(UUID clientId, byte[] secretHash, byte[] tokenHash) {
        var args = new MapSqlParameterSource("id", clientId).addValue("secret", secretHash).addValue("token", tokenHash);
        if (!authenticateClient(args)) return false;
        jdbc.update("DELETE FROM identity.api_access_token WHERE application_id = :id AND token_hash = :token", args);
        return true;
    }

    private boolean authenticateClient(MapSqlParameterSource args) {
        // The lock coordinates token creation with key rotation or deletion in the enclosing transaction.
        return !jdbc.queryForList("""
                SELECT a.id FROM identity.api_application a JOIN identity.user_account u ON u.id = a.owner_id
                WHERE a.id = :id AND a.secret_hash = :secret AND u.status = 1 FOR SHARE OF a
                """, args, UUID.class).isEmpty();
    }

    @Override
    public void purgeExpired(int limit) {
        jdbc.update("""
                DELETE FROM identity.api_access_token WHERE token_hash IN
                    (SELECT token_hash FROM identity.api_access_token WHERE expires_at <= CURRENT_TIMESTAMP
                     ORDER BY expires_at LIMIT :limit FOR UPDATE SKIP LOCKED)
                """, Map.of("limit", limit));
    }
}
