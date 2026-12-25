package com.eypasoft.euframe.user.identity.adapter.out.persistence;

import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.eypasoft.euframe.user.identity.application.privacy.UserPrivacyChange;
import com.eypasoft.euframe.user.identity.application.privacy.UserPrivacySettings.DirectMessagePolicy;
import com.eypasoft.euframe.user.identity.application.privacy.UserPrivacySettings.ProfileVisibility;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;

class UserPrivacyPersistenceIntegrationTest {
    @Test
    void partialChangesKeepOtherPreferencesAndAccountPrivacyIntact() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        var jdbc = new JdbcTemplate(dataSource);
        var adapter = new JdbcUserPrivacyAdapter(new NamedParameterJdbcTemplate(dataSource));
        var tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        long id = 9_884_001;
        jdbc.update("DELETE FROM identity.user_account WHERE id=?", id);
        jdbc.update("""
                INSERT INTO identity.user_account(id,username,password,role,status,privacy,created_at,updated_at)
                VALUES (?,'privacy-integration','x','USER',1,'FRIENDS',now(),now())
                """, id);
        try {
            var initial = adapter.find(id).orElseThrow();
            assertThat(initial.profileVisibility()).isEqualTo(ProfileVisibility.FRIENDS);
            assertThat(initial.followingListPublic()).isTrue();
            assertThat(initial.followerListPublic()).isTrue();
            assertThat(initial.birthdayPublic()).isFalse();
            assertThat(initial.directMessagePolicy()).isEqualTo(DirectMessagePolicy.ALL);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM identity.user_privacy_settings WHERE user_id=?", Long.class, id)).isZero();
            tx.executeWithoutResult(status -> adapter.update(id, new UserPrivacyChange(false, null, null, null, null)));
            tx.executeWithoutResult(status -> adapter.update(id, new UserPrivacyChange(null, null, true, null, DirectMessagePolicy.FOLLOWING_ONLY)));
            var saved = adapter.find(id).orElseThrow();
            assertThat(saved.followingListPublic()).isFalse();
            assertThat(saved.followerListPublic()).isTrue();
            assertThat(saved.birthdayPublic()).isTrue();
            assertThat(saved.directMessagePolicy()).isEqualTo(DirectMessagePolicy.FOLLOWING_ONLY);
            assertThat(saved.profileVisibility()).isEqualTo(ProfileVisibility.FRIENDS);
            long version = jdbc.queryForObject("SELECT version FROM identity.user_account WHERE id=?", Long.class, id);
            tx.executeWithoutResult(status -> adapter.update(id, new UserPrivacyChange(null, null, null, ProfileVisibility.PRIVATE, null)));
            assertThat(adapter.find(id).orElseThrow().profileVisibility()).isEqualTo(ProfileVisibility.PRIVATE);
            assertThat(adapter.find(id).orElseThrow().birthdayPublic()).isTrue();
            assertThat(jdbc.queryForObject("SELECT version FROM identity.user_account WHERE id=?", Long.class, id)).isEqualTo(version + 1);
            assertThat(adapter.find(id + 1)).isEmpty();
            jdbc.update("DELETE FROM identity.user_account WHERE id=?", id);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM identity.user_privacy_settings WHERE user_id=?", Long.class, id)).isZero();
        } finally { jdbc.update("DELETE FROM identity.user_account WHERE id=?", id); }
    }
}
