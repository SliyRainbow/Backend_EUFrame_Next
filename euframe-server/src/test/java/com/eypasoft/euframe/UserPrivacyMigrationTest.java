package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import static org.assertj.core.api.Assertions.assertThat;

class UserPrivacyMigrationTest {
    @Test
    void existingDisclosureSettingsAndMembershipsSurviveTheUpgrade() {
        try (var postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("118").load().migrate();
            var jdbc = new JdbcTemplate(source);
            jdbc.update("""
                    INSERT INTO identity.user_account(id,username,password,role,status,privacy,created_at,updated_at)
                    VALUES (99401,'privacy-before','x','USER',1,'FRIENDS',now(),now()),
                           (99402,'privacy-other','x','USER',1,'PRIVATE',now(),now())
                    """);
            jdbc.update("INSERT INTO identity.user_follow(follower_id,following_id) VALUES (99401,99402)");
            jdbc.update("""
                    INSERT INTO collection.user_collection(owner_id,name,visibility,is_default)
                    VALUES (99401,'Existing','PRIVATE',true)
                    """);
            var users = jdbc.queryForList("SELECT * FROM identity.user_account ORDER BY id");
            var follows = jdbc.queryForList("SELECT * FROM identity.user_follow ORDER BY id");
            var collections = jdbc.queryForList("SELECT * FROM collection.user_collection ORDER BY id");
            var flyway = Flyway.configure().dataSource(source).load();
            flyway.migrate();
            assertThat(jdbc.queryForList("SELECT * FROM identity.user_account ORDER BY id")).isEqualTo(users);
            assertThat(jdbc.queryForList("SELECT * FROM identity.user_follow ORDER BY id")).isEqualTo(follows);
            assertThat(jdbc.queryForList("SELECT * FROM collection.user_collection ORDER BY id")).isEqualTo(collections);
            jdbc.update("INSERT INTO identity.user_privacy_settings(user_id) VALUES (99401)");
            assertThat(jdbc.queryForMap("""
                    SELECT following_list_public,follower_list_public,birthday_public
                    FROM identity.user_privacy_settings WHERE user_id=99401
                    """)).containsEntry("following_list_public", true).containsEntry("follower_list_public", true)
                    .containsEntry("birthday_public", false);
            jdbc.update("UPDATE identity.user_privacy_settings SET follower_list_public=false WHERE user_id=99401");
            assertThat(flyway.migrate().migrationsExecuted).isZero();
            assertThat(jdbc.queryForObject("SELECT follower_list_public FROM identity.user_privacy_settings WHERE user_id=99401",
                    Boolean.class)).isFalse();
        }
    }
}
