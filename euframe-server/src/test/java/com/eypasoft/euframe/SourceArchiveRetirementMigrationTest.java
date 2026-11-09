package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SourceArchiveRetirementMigrationTest {
    @Test
    void preservesAttributionAndRefusesToDropUnprocessedSourceFacts() {
        try (var postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("107").load().migrate();
            var jdbc = new JdbcTemplate(source);
            jdbc.update("""
                    INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at)
                    VALUES(98001,'guest-fixture','unused','USER',2,now(),now()),
                          (98002,'member-fixture','unused','USER',1,now(),now())
                    """);
            jdbc.update("INSERT INTO content.article(id,author_id,article_type,status,visibility,title,body_html,published_at)"
                    + " VALUES(98001,98002,'LITERATURE','PUBLISHED','PUBLIC','fixture','',now())");
            jdbc.update("INSERT INTO interaction.comment(id,article_id,user_id,content_text) VALUES(98001,98001,98001,'guest')");
            jdbc.update("INSERT INTO interaction.comment(id,article_id,user_id,parent_id,reply_to_user_id,content_text)"
                    + " VALUES(98002,98001,98002,98001,98001,'answer')");
            jdbc.update("INSERT INTO interaction.legacy_guest_attribution(comment_id,author_name,reply_to_name)"
                    + " VALUES(98001,'游客甲',NULL),(98002,NULL,'游客甲')");
            jdbc.update("INSERT INTO system.data_import_batch(id,source_system,source_sha256,plan_sha256,summary)"
                    + " VALUES('retirement-fixture','fixture',repeat('a',64),repeat('b',64),'{}')");
            jdbc.update("INSERT INTO identity.legacy_account(source_system,source_user_id,user_id,source_points,source_balance,source_experience,batch_id)"
                    + " VALUES('fixture',7,98002,0,0,0,'retirement-fixture')");
            jdbc.update("INSERT INTO ledger.user_wallet(user_id,points,balance) VALUES(98002,17,12.34)");
            jdbc.update("INSERT INTO identity.content_access_pass_plan(id,name,max_rating,duration_days,price_points)"
                    + " VALUES(98001,'成交前名称','TEEN',30,100)");
            jdbc.update("""
                    INSERT INTO identity.content_access_pass_purchase(purchase_no,user_id,plan_id,max_rating,
                        duration_days,payment_method,paid_points,pass_change,age_attested,idempotency_key)
                    VALUES('native-before',98002,98001,'TEEN',30,'POINTS',100,'GRANT',false,'before-key')
                    """);

            var flyway = Flyway.configure().dataSource(source).load();
            assertThatThrownBy(flyway::migrate).hasStackTraceContaining("requires verified offline conversion/export");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM interaction.legacy_guest_attribution", Long.class)).isEqualTo(2);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.columns WHERE table_schema='interaction'"
                    + " AND table_name='comment' AND column_name='guest_author_name'", Long.class)).isZero();
            assertThat(jdbc.queryForObject("SELECT plan_name FROM identity.content_access_pass_purchase WHERE purchase_no='native-before'",
                    String.class)).isEqualTo("成交前名称");

            jdbc.update("DELETE FROM identity.legacy_account WHERE source_system='fixture'");
            flyway.migrate();
            assertThat(flyway.migrate().migrationsExecuted).isZero();
            assertThat(jdbc.queryForObject("SELECT guest_author_name FROM interaction.comment WHERE id=98001", String.class))
                    .isEqualTo("游客甲");
            assertThat(jdbc.queryForObject("SELECT guest_reply_to_name FROM interaction.comment WHERE id=98002", String.class))
                    .isEqualTo("游客甲");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.tables WHERE table_schema IN"
                    + " ('identity','commerce','ledger','growth','interaction') AND table_name LIKE 'legacy\\_%' ESCAPE '\\'", Long.class)).isZero();
            assertThat(jdbc.queryForObject("SELECT balance FROM ledger.user_wallet WHERE user_id=98002", java.math.BigDecimal.class))
                    .isEqualByComparingTo("12.34");
            assertThat(jdbc.queryForObject("SELECT points FROM ledger.user_wallet WHERE user_id=98002", Long.class)).isEqualTo(17);
            assertThatThrownBy(() -> jdbc.update("""
                    INSERT INTO identity.content_access_pass_purchase(purchase_no,user_id,plan_name,max_rating,
                        payment_method,paid_points,pass_change,age_attested,idempotency_key)
                    VALUES('invalid-native',98002,'incomplete','TEEN','POINTS',100,'UNKNOWN',false,'invalid-key')
                    """)).hasMessageContaining("ck_content_access_pass_purchase_evidence");
        }
    }
}
