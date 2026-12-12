package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

class PhysicalCategoryRetirementMigrationTest {
    @Test
    void removesOnlyTheUnusedSeedCategoryAndLeavesProductAssignmentsUnchanged() {
        try (var postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("126").load().migrate();
            var jdbc = new JdbcTemplate(source);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM commerce.product_category WHERE slug='physical'", Long.class)).isEqualTo(1);
            jdbc.update("INSERT INTO commerce.product_category(slug,display_name) VALUES ('test-badges','徽章')");
            var categories = jdbc.queryForList("SELECT * FROM commerce.product_category WHERE slug <> 'physical' ORDER BY id");
            var products = jdbc.queryForList("SELECT * FROM commerce.product ORDER BY id");
            var flyway = Flyway.configure().dataSource(source).target("127").load();
            flyway.migrate();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM commerce.product_category WHERE slug='physical'", Long.class)).isZero();
            assertThat(jdbc.queryForList("SELECT * FROM commerce.product_category ORDER BY id")).isEqualTo(categories);
            assertThat(jdbc.queryForList("SELECT * FROM commerce.product ORDER BY id")).isEqualTo(products);
            assertThat(flyway.migrate().migrationsExecuted).isZero();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void preservesTheCategoryWhenItHasChildrenOrProducts(boolean hasChildren) {
        try (var postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("126").load().migrate();
            var jdbc = new JdbcTemplate(source);
            if (hasChildren) {
                jdbc.update("""
                        INSERT INTO commerce.product_category(parent_id,slug,display_name)
                        SELECT id,'test-child','子分类' FROM commerce.product_category WHERE slug='physical'
                        """);
            } else {
                long owner = jdbc.queryForObject("""
                        INSERT INTO identity.user_account(username,password,role,status,created_at,updated_at)
                        VALUES ('physical-probe','x','USER',1,now(),now()) RETURNING id
                        """, Long.class);
                long merchant = jdbc.queryForObject("INSERT INTO commerce.merchant(owner_user_id,display_name) VALUES (?, '测试店') RETURNING id",
                        Long.class, owner);
                jdbc.update("""
                        INSERT INTO commerce.product(merchant_id,title,category_id)
                        SELECT ?,'已归类商品',id FROM commerce.product_category WHERE slug='physical'
                        """, merchant);
            }
            var before = jdbc.queryForList("SELECT * FROM commerce.product_category ORDER BY id");
            var products = jdbc.queryForList("SELECT * FROM commerce.product ORDER BY id");
            Flyway.configure().dataSource(source).target("127").load().migrate();
            assertThat(jdbc.queryForList("SELECT * FROM commerce.product_category ORDER BY id")).isEqualTo(before);
            assertThat(jdbc.queryForList("SELECT * FROM commerce.product ORDER BY id")).isEqualTo(products);
        }
    }
}
