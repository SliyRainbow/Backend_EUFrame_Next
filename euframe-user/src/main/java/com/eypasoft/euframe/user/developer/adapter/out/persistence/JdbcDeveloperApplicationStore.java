package com.eypasoft.euframe.user.developer.adapter.out.persistence;

import com.eypasoft.euframe.user.developer.application.port.in.ManageDeveloperApplications.Application;
import com.eypasoft.euframe.user.developer.application.port.out.DeveloperApplicationStore;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Repository
public class JdbcDeveloperApplicationStore implements DeveloperApplicationStore {

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcDeveloperApplicationStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Application> list(long ownerId) {
        record RawApplication(UUID id, String name, boolean confidential, Instant createdAt) { }
        List<RawApplication> rows = jdbc.query("""
                SELECT id, name, (secret_hash IS NOT NULL) AS confidential, created_at
                FROM identity.api_application
                WHERE owner_id = :owner
                ORDER BY created_at, id
                """, Map.of("owner", ownerId), (rs, row) -> new RawApplication(
                rs.getObject("id", UUID.class),
                rs.getString("name"),
                rs.getBoolean("confidential"),
                rs.getTimestamp("created_at").toInstant()));
        if (rows.isEmpty()) return List.of();

        Map<UUID, List<String>> redirectMap = new LinkedHashMap<>();
        for (RawApplication row : rows) {
            redirectMap.put(row.id(), new ArrayList<>());
        }
        jdbc.query("""
                SELECT r.application_id, r.redirect_uri
                FROM identity.api_application_redirect_uri r
                JOIN identity.api_application a ON a.id = r.application_id
                WHERE a.owner_id = :owner
                ORDER BY r.application_id, r.position
                """, Map.of("owner", ownerId), rs -> {
            List<String> target = redirectMap.get(rs.getObject("application_id", UUID.class));
            if (target != null) target.add(rs.getString("redirect_uri"));
        });

        return rows.stream()
                .map(row -> new Application(
                        row.id(),
                        row.name(),
                        row.confidential(),
                        List.copyOf(redirectMap.getOrDefault(row.id(), List.of())),
                        row.createdAt()))
                .toList();
    }

    @Override
    public Optional<Application> register(
            long ownerId,
            UUID clientId,
            String name,
            byte[] secretHash,
            List<String> redirectUris,
            int maximum
    ) {
        var args = new MapSqlParameterSource("owner", ownerId)
                .addValue("id", clientId)
                .addValue("name", name)
                .addValue("hash", secretHash, Types.BINARY)
                .addValue("maximum", maximum);
        jdbc.queryForObject("SELECT id FROM identity.user_account WHERE id = :owner AND status = 1 FOR UPDATE", args, Long.class);
        List<Instant> created = jdbc.query("""
                INSERT INTO identity.api_application(id, owner_id, name, secret_hash)
                SELECT :id, :owner, :name, :hash
                WHERE (SELECT count(*) FROM identity.api_application WHERE owner_id = :owner) < :maximum
                RETURNING created_at
                """, args, (rs, row) -> rs.getTimestamp("created_at").toInstant());
        if (created.isEmpty()) return Optional.empty();

        replaceRedirectUris(clientId, redirectUris);
        return Optional.of(new Application(clientId, name, secretHash != null, List.copyOf(redirectUris), created.getFirst()));
    }

    @Override
    public Optional<Application> update(long ownerId, UUID clientId, String name, List<String> redirectUris) {
        var args = new MapSqlParameterSource("owner", ownerId).addValue("id", clientId).addValue("name", name);
        record UpdatedRow(boolean confidential, Instant createdAt) { }
        var updated = jdbc.query("""
                UPDATE identity.api_application
                SET name = :name
                WHERE id = :id AND owner_id = :owner
                RETURNING (secret_hash IS NOT NULL) AS confidential, created_at
                """, args, (rs, row) -> new UpdatedRow(rs.getBoolean("confidential"), rs.getTimestamp("created_at").toInstant()));
        if (updated.isEmpty()) return Optional.empty();

        replaceRedirectUris(clientId, redirectUris);
        UpdatedRow hit = updated.getFirst();
        return Optional.of(new Application(clientId, name, hit.confidential(), List.copyOf(redirectUris), hit.createdAt()));
    }

    @Override
    public RotateOutcome rotate(long ownerId, UUID clientId, byte[] newSecretHash) {
        var keyArgs = Map.of("owner", ownerId, "id", clientId);
        List<Boolean> confidentialFlags = jdbc.query("""
                SELECT (secret_hash IS NOT NULL) AS confidential
                FROM identity.api_application
                WHERE id = :id AND owner_id = :owner
                FOR UPDATE
                """, keyArgs, (rs, row) -> rs.getBoolean("confidential"));
        if (confidentialFlags.isEmpty()) return RotateOutcome.NOT_FOUND;
        if (!Boolean.TRUE.equals(confidentialFlags.getFirst())) return RotateOutcome.PUBLIC_CLIENT;

        var updateArgs = new MapSqlParameterSource("owner", ownerId)
                .addValue("id", clientId)
                .addValue("hash", newSecretHash, Types.BINARY);
        jdbc.update("UPDATE identity.api_application SET secret_hash = :hash WHERE id = :id AND owner_id = :owner", updateArgs);
        jdbc.update("DELETE FROM identity.oauth_authorization_code WHERE application_id = :id", Map.of("id", clientId));
        return RotateOutcome.ROTATED;
    }

    @Override
    public Optional<Application> findOwned(long ownerId, UUID clientId) {
        var args = Map.of("owner", ownerId, "id", clientId);
        record Row(String name, boolean confidential, Instant createdAt) { }
        var rows = jdbc.query("""
                SELECT name, (secret_hash IS NOT NULL) AS confidential, created_at
                FROM identity.api_application
                WHERE id = :id AND owner_id = :owner
                """, args, (rs, row) -> new Row(rs.getString("name"), rs.getBoolean("confidential"),
                rs.getTimestamp("created_at").toInstant()));
        if (rows.isEmpty()) return Optional.empty();
        Row hit = rows.getFirst();
        return Optional.of(new Application(clientId, hit.name(), hit.confidential(), loadRedirectUris(clientId), hit.createdAt()));
    }

    @Override
    public Optional<RegisteredClient> findActiveClient(UUID clientId) {
        record RawClient(String name, String username, String nickname, boolean confidential, byte[] secretHash) { }
        var rows = jdbc.query("""
                SELECT a.name, u.username, COALESCE(NULLIF(btrim(u.nickname), ''), u.username) AS nickname,
                       (a.secret_hash IS NOT NULL) AS confidential, a.secret_hash
                FROM identity.api_application a
                JOIN identity.user_account u ON u.id = a.owner_id
                WHERE a.id = :id AND u.status = 1
                """, Map.of("id", clientId), (rs, row) -> new RawClient(
                rs.getString("name"),
                rs.getString("username"),
                rs.getString("nickname"),
                rs.getBoolean("confidential"),
                rs.getBytes("secret_hash")));
        if (rows.isEmpty()) return Optional.empty();
        RawClient hit = rows.getFirst();
        return Optional.of(new RegisteredClient(
                clientId,
                hit.name(),
                hit.username(),
                hit.nickname(),
                hit.confidential(),
                hit.secretHash(),
                loadRedirectUris(clientId)));
    }

    @Override
    public boolean delete(long ownerId, UUID clientId) {
        return jdbc.update("DELETE FROM identity.api_application WHERE id = :id AND owner_id = :owner",
                Map.of("id", clientId, "owner", ownerId)) == 1;
    }

    private List<String> loadRedirectUris(UUID clientId) {
        return jdbc.queryForList("""
                SELECT redirect_uri
                FROM identity.api_application_redirect_uri
                WHERE application_id = :id
                ORDER BY position
                """, Map.of("id", clientId), String.class);
    }

    private void replaceRedirectUris(UUID clientId, List<String> redirectUris) {
        jdbc.update("DELETE FROM identity.api_application_redirect_uri WHERE application_id = :id", Map.of("id", clientId));
        if (redirectUris.isEmpty()) return;
        MapSqlParameterSource[] batch = new MapSqlParameterSource[redirectUris.size()];
        for (int index = 0; index < redirectUris.size(); index++) {
            batch[index] = new MapSqlParameterSource("id", clientId)
                    .addValue("position", index)
                    .addValue("uri", redirectUris.get(index));
        }
        jdbc.batchUpdate("""
                INSERT INTO identity.api_application_redirect_uri(application_id, position, redirect_uri)
                VALUES (:id, :position, :uri)
                """, batch);
    }
}
