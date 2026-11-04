package com.eypasoft.euframe.user.identity.adapter.out.persistence;

import com.eypasoft.euframe.user.identity.application.EmailVerificationPurpose;
import com.eypasoft.euframe.user.identity.application.port.out.EmailVerificationStore;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Types;
import java.time.Duration;
import java.util.List;

@Repository
public class JdbcEmailVerificationAdapter implements EmailVerificationStore {

    /** 过期超过一天的行才清：刚过期的还要用来回答「验证码已过期」 */
    private static final String PURGE = """
            DELETE FROM identity.email_verification
            WHERE id IN (SELECT id FROM identity.email_verification
                         WHERE expires_at < CURRENT_TIMESTAMP - interval '1 day'
                         LIMIT 500)
            """;

    private static final String TARGET = """
            purpose = :purpose AND email_normalized = :email AND user_id IS NOT DISTINCT FROM :userId
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcEmailVerificationAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void save(EmailVerificationPurpose purpose, String email, Long userId, String digest, Duration lifetime) {
        jdbc.update(PURGE, new MapSqlParameterSource());
        jdbc.update("""
                INSERT INTO identity.email_verification (purpose, email_normalized, user_id, code_digest, created_at, expires_at)
                VALUES (:purpose, :email, :userId, :digest, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP + :seconds * interval '1 second')
                ON CONFLICT ON CONSTRAINT uk_email_verification_target DO UPDATE
                SET code_digest = EXCLUDED.code_digest, attempts = 0, created_at = EXCLUDED.created_at,
                    expires_at = EXCLUDED.expires_at, consumed_at = NULL
                """, target(purpose, email, userId)
                .addValue("digest", digest)
                .addValue("seconds", lifetime.toSeconds()));
    }

    @Override
    public boolean consume(EmailVerificationPurpose purpose, String email, Long userId, String digest, int maxAttempts) {
        List<Long> consumed = jdbc.queryForList("UPDATE identity.email_verification SET consumed_at = clock_timestamp() WHERE "
                + TARGET + """
                  AND consumed_at IS NULL AND expires_at > CURRENT_TIMESTAMP
                  AND attempts < :maxAttempts AND code_digest = :digest
                RETURNING id
                """, target(purpose, email, userId).addValue("digest", digest).addValue("maxAttempts", maxAttempts), Long.class);
        return !consumed.isEmpty();
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int recordFailure(EmailVerificationPurpose purpose, String email, Long userId, int maxAttempts) {
        List<Integer> attempts = jdbc.queryForList("UPDATE identity.email_verification SET attempts = LEAST(attempts + 1, :maxAttempts) WHERE "
                + TARGET + """
                  AND consumed_at IS NULL AND expires_at > CURRENT_TIMESTAMP
                RETURNING attempts
                """, target(purpose, email, userId).addValue("maxAttempts", maxAttempts), Integer.class);
        return attempts.isEmpty() ? -1 : attempts.getFirst();
    }

    private static MapSqlParameterSource target(EmailVerificationPurpose purpose, String email, Long userId) {
        return new MapSqlParameterSource()
                .addValue("purpose", purpose.name())
                .addValue("email", email)
                .addValue("userId", userId, Types.BIGINT);
    }
}
