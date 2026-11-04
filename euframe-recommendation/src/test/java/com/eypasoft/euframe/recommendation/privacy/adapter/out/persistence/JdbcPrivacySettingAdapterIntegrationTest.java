package com.eypasoft.euframe.recommendation.privacy.adapter.out.persistence;

import com.eypasoft.euframe.recommendation.privacy.application.PrivacySettingService;
import com.eypasoft.euframe.recommendation.privacy.domain.PrivacySetting;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

class JdbcPrivacySettingAdapterIntegrationTest {
    private static final long USER = 9_770_101L;

    private JdbcTemplate jdbc;
    private JdbcPrivacySettingAdapter settings;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        settings = new JdbcPrivacySettingAdapter(new NamedParameterJdbcTemplate(dataSource));
        cleanup();
        jdbc.update("""
                INSERT INTO identity.user_account (id, username, password, role, status,
                                                   created_at, updated_at, version, token_version)
                VALUES (?, ?, 'integration-test', 'USER', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, USER, "privacy-" + USER);
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void someoneWhoNeverChangedAnythingGetsTheDefaults() {
        assertThat(settings.find(USER)).isEmpty();
        assertThat(new PrivacySettingService(settings).settingOf(USER)).isEqualTo(PrivacySetting.DEFAULT);
    }

    @Test
    void savingTwiceKeepsOneRowWithTheLatestChoice() {
        settings.save(USER, new PrivacySetting(false, true));
        settings.save(USER, new PrivacySetting(true, false));

        assertThat(settings.find(USER)).contains(new PrivacySetting(true, false));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM recommendation.privacy_setting WHERE user_id = ?",
                Integer.class, USER)).isEqualTo(1);
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM identity.user_account WHERE id = ?", USER);
    }
}
