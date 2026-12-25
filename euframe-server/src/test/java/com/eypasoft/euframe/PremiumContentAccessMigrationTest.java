package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PremiumContentAccessMigrationTest {
    @Test
    void publishesTwoDurationsWithoutChangingGrantedAccessOrOldPurchases() {
        try (var postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("115").load().migrate();
            var jdbc = new JdbcTemplate(source);
            jdbc.update("""
                    INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at)
                    VALUES(991601,'premium-migration','x','USER',1,now(),now())
                    """);
            jdbc.update("""
                    INSERT INTO identity.content_access_pass(user_id,max_rating,method,granted_at,expires_at)
                    VALUES(991601,'ADULT','ADMIN_GRANT',now(),NULL)
                    """);
            jdbc.update("""
                    INSERT INTO identity.content_access_pass_plan(name,max_rating,duration_days,price_points,listed)
                    VALUES('Old tier','TEEN',30,500,true)
                    """);
            var before = jdbc.queryForList("SELECT * FROM identity.content_access_pass ORDER BY id");
            var purchases = jdbc.queryForList("SELECT * FROM identity.content_access_pass_purchase ORDER BY id");
            Flyway.configure().dataSource(source).load().migrate();
            assertThat(jdbc.queryForList("SELECT * FROM identity.content_access_pass ORDER BY id")).isEqualTo(before);
            assertThat(jdbc.queryForList("SELECT * FROM identity.content_access_pass_purchase ORDER BY id")).isEqualTo(purchases);
            assertThat(jdbc.queryForList("""
                    SELECT duration_days,price_points FROM identity.content_access_pass_plan WHERE listed ORDER BY duration_days
                    """)).containsExactly(java.util.Map.of("duration_days", 15, "price_points", 256L),
                    java.util.Map.of("duration_days", 30, "price_points", 620L));
            jdbc.update("""
                    INSERT INTO identity.content_access_pass_plan(name,max_rating,duration_days,price_points,listed)
                    VALUES('All-Ages VIP','TEEN',90,500,true)
                    """);
            assertThatThrownBy(() -> jdbc.update("""
                    INSERT INTO identity.content_access_pass_plan(name,max_rating,duration_days,price_points,listed)
                    VALUES('Invalid','GENERAL',30,500,true)
                    """)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThatThrownBy(() -> jdbc.update("""
                    INSERT INTO identity.content_access_pass_plan(name,max_rating,duration_days,price_points,listed)
                    VALUES('Duplicate','ADULT',30,500,true)
                    """)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        }
    }
}
