package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CommunityAccountReferencesMigrationTest {
    @Test
    void restoresReplyProjectionAndEnforcesAccountDeletionPolicies() {
        try (var postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("109").load().migrate();
            var jdbc = new JdbcTemplate(source);
            jdbc.update("""
                    INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at)
                    VALUES(99101,'reference-author','x','USER',1,now(),now()),
                          (99102,'reference-recipient','x','USER',1,now(),now()),
                          (99103,'reference-actor','x','USER',1,now(),now()),
                          (99104,'reference-follower','x','USER',1,now(),now())
                    """);
            jdbc.update("INSERT INTO forum.board(id,slug,name) VALUES(99101,'reference-board','Board')");
            jdbc.update("""
                    INSERT INTO forum.topic(id,board_id,author_id,title,content_html,status,published_at,last_reply_user_id)
                    VALUES(99101,99101,99101,'Topic','Body','PUBLISHED',now(),99999)
                    """);
            jdbc.update("""
                    INSERT INTO forum.reply(id,topic_id,author_id,floor_no,content_html,created_at)
                    VALUES(99101,99101,99101,1,'First','2026-01-01T00:00:00Z'),
                          (99102,99101,99101,2,'Latest','2026-01-02T00:00:00Z')
                    """);
            jdbc.update("""
                    INSERT INTO message.notification(id,user_id,type,actor_id,target_type,target_id,payload)
                    VALUES(99101,99102,'FORUM_REPLY',99999,'TOPIC','99101','{}'),
                          (99102,99102,'FORUM_REPLY',99103,'TOPIC','99101','{}')
                    """);
            var flyway = Flyway.configure().dataSource(source).load();
            flyway.migrate();
            assertThat(flyway.migrate().migrationsExecuted).isZero();
            assertThat(jdbc.queryForObject("SELECT last_reply_user_id FROM forum.topic WHERE id=99101", Long.class)).isEqualTo(99101);
            assertThat(jdbc.queryForObject("SELECT last_reply_at=(SELECT created_at FROM forum.reply WHERE id=99102)"
                    + " FROM forum.topic WHERE id=99101", Boolean.class)).isTrue();
            assertThat(jdbc.queryForObject("SELECT actor_id FROM message.notification WHERE id=99101", Long.class)).isNull();
            assertThatThrownBy(() -> jdbc.update("UPDATE forum.reply SET author_id=99999 WHERE id=99101"))
                    .hasMessageContaining("fk_forum_reply_author");
            assertThatThrownBy(() -> jdbc.update("DELETE FROM identity.user_account WHERE id=99101"))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThatThrownBy(() -> jdbc.update("UPDATE message.notification SET user_id=99999 WHERE id=99101"))
                    .hasMessageContaining("fk_notification_recipient");
            jdbc.update("DELETE FROM identity.user_account WHERE id=99103");
            assertThat(jdbc.queryForObject("SELECT actor_id FROM message.notification WHERE id=99102", Long.class)).isNull();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM message.notification WHERE user_id=99102", Long.class)).isEqualTo(2);
            jdbc.update("DELETE FROM identity.user_account WHERE id=99102");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM message.notification WHERE user_id=99102", Long.class)).isZero();
            jdbc.update("INSERT INTO forum.board_follow(board_id,user_id) VALUES(99101,99104)");
            // A subscription carries a board counter; account removal must use the
            // business operation rather than silently cascading only the relation.
            assertThatThrownBy(() -> jdbc.update("DELETE FROM identity.user_account WHERE id=99104"))
                    .hasMessageContaining("fk_forum_board_follow_user");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM forum.board_follow WHERE user_id=99104", Long.class)).isEqualTo(1);
        }
    }
}
