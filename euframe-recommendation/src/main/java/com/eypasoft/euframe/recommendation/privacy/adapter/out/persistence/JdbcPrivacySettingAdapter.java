package com.eypasoft.euframe.recommendation.privacy.adapter.out.persistence;

import com.eypasoft.euframe.recommendation.privacy.application.port.out.PrivacySettingPort;
import com.eypasoft.euframe.recommendation.privacy.domain.PrivacySetting;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public class JdbcPrivacySettingAdapter implements PrivacySettingPort {
    private final NamedParameterJdbcTemplate jdbc;

    public JdbcPrivacySettingAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<PrivacySetting> find(long userId) {
        return jdbc.query("""
                SELECT history_enabled, personalized_enabled
                FROM recommendation.privacy_setting
                WHERE user_id = :userId
                """, new MapSqlParameterSource("userId", userId),
                (rs, rowNumber) -> new PrivacySetting(rs.getBoolean("history_enabled"), rs.getBoolean("personalized_enabled")))
                .stream().findFirst();
    }

    @Override
    public void save(long userId, PrivacySetting setting) {
        jdbc.update("""
                INSERT INTO recommendation.privacy_setting (user_id, history_enabled, personalized_enabled)
                VALUES (:userId, :historyEnabled, :personalizedEnabled)
                ON CONFLICT (user_id) DO UPDATE
                SET history_enabled = EXCLUDED.history_enabled,
                    personalized_enabled = EXCLUDED.personalized_enabled,
                    updated_at = CURRENT_TIMESTAMP
                """, new MapSqlParameterSource("userId", userId)
                .addValue("historyEnabled", setting.historyEnabled())
                .addValue("personalizedEnabled", setting.personalizedEnabled()));
    }
}
