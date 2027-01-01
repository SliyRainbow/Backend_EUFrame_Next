package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ContentTagMaintainedCountsMigrationTest {
    @Test
    void backfillsExistingTagUsageAndAliasCountsAndInstallsConstraintsAndIndex() {
        try (var postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            var source = new DriverManagerDataSource(
                    postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("196").load().migrate();
            var jdbc = new JdbcTemplate(source);

            long author = jdbc.queryForObject("""
                    INSERT INTO identity.user_account (username, password, role, status, created_at, updated_at)
                    VALUES ('tag-count-mig', 'x', 'USER', 1, now(), now()) RETURNING id
                    """, Long.class);
            long canonical = jdbc.queryForObject(
                    "INSERT INTO content.tag (name, normalized_name) VALUES ('Twilight', 'twilight') RETURNING id",
                    Long.class);
            long aliasOne = jdbc.queryForObject(
                    "INSERT INTO content.tag (name, normalized_name) VALUES ('TS', 'ts') RETURNING id",
                    Long.class);
            long aliasTwo = jdbc.queryForObject(
                    "INSERT INTO content.tag (name, normalized_name) VALUES ('Sparkle', 'sparkle') RETURNING id",
                    Long.class);
            long unused = jdbc.queryForObject(
                    "INSERT INTO content.tag (name, normalized_name) VALUES ('Unused', 'unused') RETURNING id",
                    Long.class);

            long article1 = jdbc.queryForObject("""
                    INSERT INTO content.article (author_id, article_type, status, visibility, title, body_html, published_at)
                    VALUES (?, 'LITERATURE', 'PUBLISHED', 'PUBLIC', 'A1', '', CURRENT_TIMESTAMP) RETURNING id
                    """, Long.class, author);
            long article2 = jdbc.queryForObject("""
                    INSERT INTO content.article (author_id, article_type, status, visibility, title, body_html, published_at)
                    VALUES (?, 'LITERATURE', 'PUBLISHED', 'PUBLIC', 'A2', '', CURRENT_TIMESTAMP) RETURNING id
                    """, Long.class, author);

            jdbc.update("INSERT INTO content.article_tag (article_id, tag_id, position) VALUES (?, ?, 0)",
                    article1, canonical);
            jdbc.update("INSERT INTO content.article_tag (article_id, tag_id, position) VALUES (?, ?, 0)",
                    article2, canonical);
            jdbc.update("INSERT INTO content.tag_alias (tag_id, canonical_tag_id, created_by) VALUES (?, ?, ?)",
                    aliasOne, canonical, author);
            jdbc.update("INSERT INTO content.tag_alias (tag_id, canonical_tag_id, created_by) VALUES (?, ?, ?)",
                    aliasTwo, canonical, author);

            var flyway = Flyway.configure().dataSource(source).load();
            assertThat(flyway.migrate().migrationsExecuted).isGreaterThanOrEqualTo(1);

            assertThat(jdbc.queryForMap("SELECT usage_count, alias_count FROM content.tag WHERE id = ?", canonical))
                    .containsEntry("usage_count", 2)
                    .containsEntry("alias_count", 2);
            assertThat(jdbc.queryForMap("SELECT usage_count, alias_count FROM content.tag WHERE id = ?", aliasOne))
                    .containsEntry("usage_count", 0)
                    .containsEntry("alias_count", 0);
            assertThat(jdbc.queryForMap("SELECT usage_count, alias_count FROM content.tag WHERE id = ?", unused))
                    .containsEntry("usage_count", 0)
                    .containsEntry("alias_count", 0);

            assertThat(jdbc.queryForObject(
                    "SELECT to_regclass('content.idx_content_tag_usage_id') IS NOT NULL", Boolean.class)).isTrue();
            assertThatThrownBy(() -> jdbc.update("UPDATE content.tag SET usage_count = -1 WHERE id = ?", unused))
                    .hasMessageContaining("ck_content_tag_usage_count");
            assertThatThrownBy(() -> jdbc.update("UPDATE content.tag SET alias_count = -1 WHERE id = ?", unused))
                    .hasMessageContaining("ck_content_tag_alias_count");
            assertThat(flyway.migrate().migrationsExecuted).isZero();
        }
    }
}
