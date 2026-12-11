package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;

import java.sql.DriverManager;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证 V143 迁移仅将已拆入 {@code content.document_route} 的历史归档文档记录标记软删除，
 * 不影响普通创作者的归档作品或正常公开作品。
 */
class RetireMigratedDocumentationArticlesMigrationTest {

    @Test
    void softDeletesOnlyMigratedDocumentationArticlesAndPreservesRegularWorks() throws Exception {
        try (var postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            migrate(postgres, "142");
            try (var connection = DriverManager.getConnection(
                    postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                 var sql = connection.createStatement()) {
                sql.execute("""
                        INSERT INTO identity.user_account(id, username, password, role, status, created_at, updated_at)
                        VALUES (99101, 'doc-admin', 'unused', 'ADMIN', 1, now(), now());

                        INSERT INTO content.article(
                            id, author_id, article_type, status, visibility, title, summary, body_html,
                            published_at, created_at, updated_at
                        ) VALUES
                            (99101, 99101, 'LITERATURE', 'ARCHIVED', 'PRIVATE', '拥有一个账号', '', '', null, now(), now()),
                            (99102, 99101, 'LITERATURE', 'ARCHIVED', 'PRIVATE', '普通归档小说', '', '', null, now(), now()),
                            (99103, 99101, 'LITERATURE', 'PUBLISHED', 'PUBLIC', '正常连载小说', '', '', now(), now(), now());

                        INSERT INTO content.document(
                            id, category_id, slug, title, summary, body_html, search_text, status,
                            position, created_by, updated_by, published_at
                        ) VALUES (
                            99101, 1, 'migrated-account-guide', '注册与登录指南', '', '<p>Guide</p>', 'guide',
                            'PUBLISHED', 0, 99101, 99101, now()
                        );

                        INSERT INTO content.document_route(path, document_id)
                        VALUES ('/512.html', 99101), ('/literature/99101', 99101);
                        """);

                migrate(postgres, "143");

                try (var rows = sql.executeQuery(
                        "SELECT id, deleted_at IS NOT NULL AS retired FROM content.article WHERE id IN (99101, 99102, 99103) ORDER BY id")) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getLong("id")).isEqualTo(99101L);
                    assertThat(rows.getBoolean("retired")).isTrue();

                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getLong("id")).isEqualTo(99102L);
                    assertThat(rows.getBoolean("retired")).isFalse();

                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getLong("id")).isEqualTo(99103L);
                    assertThat(rows.getBoolean("retired")).isFalse();
                }

                try (var routeRows = sql.executeQuery(
                        "SELECT d.slug FROM content.document_route r JOIN content.document d ON d.id = r.document_id WHERE r.path = '/literature/99101'")) {
                    assertThat(routeRows.next()).isTrue();
                    assertThat(routeRows.getString("slug")).isEqualTo("migrated-account-guide");
                }
            }
        }
    }

    private static void migrate(PostgreSQLContainer<?> database, String target) {
        Flyway.configure()
                .dataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword())
                .locations("classpath:db/migration")
                .target(target)
                .load()
                .migrate();
    }
}
