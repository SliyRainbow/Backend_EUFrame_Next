package com.eypasoft.euframe;

import com.eypasoft.euframe.content.adapter.out.persistence.JdbcDocumentationStore;
import com.eypasoft.euframe.content.adapter.out.sanitization.JsoupContentBodyPolicy;
import com.eypasoft.euframe.content.adapter.out.sanitization.JsoupRichTextSanitizer;
import com.eypasoft.euframe.content.application.command.DocumentationService;
import com.eypasoft.euframe.content.api.query.DocumentationView;
import com.eypasoft.euframe.testsupport.PostgresTestImage;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

import java.sql.DriverManager;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证 V153-V157 用户文档迁移：
 * 1. 全站文档分类与 18 篇官方指南统一使用无连字符的简洁英文单词地址标识；
 * 2. 旧版带连字符路径在 {@code content.document_route} 中保留永久重定向别名；
 * 3. 所有预置正文经后台富文本净化器重新编辑保存后仍保持完整排版结构。
 */
class OpenApiDocumentationMigrationTest {

    private static final List<String> ALL_DOCUMENT_SLUGS = List.of(
            "account", "navigation", "search", "profile", "personalize",
            "publishing", "formatting",
            "forum", "posting", "rules",
            "shopping", "merchant",
            "openapi", "oauth", "integrations",
            "about", "privacy", "terms"
    );

    @Test
    void seedsSingleWordDocumentationCatalogWithLegacyRouteAliasesAndEditableRichText() throws Exception {
        try (var postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            migrate(postgres, "152");
            try (var connection = DriverManager.getConnection(
                    postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                 var sql = connection.createStatement()) {
                sql.execute("""
                        INSERT INTO identity.user_account(id, username, password, role, status, created_at, updated_at)
                        VALUES (99501, 'openapi-doc-admin', 'unused', 'ADMIN', 1, now(), now());
                        """);
            }

            migrate(postgres, "157");

            var dataSource = new DriverManagerDataSource(
                    postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            var service = new DocumentationService(
                    new JdbcDocumentationStore(new NamedParameterJdbcTemplate(dataSource)),
                    new JsoupRichTextSanitizer(),
                    new JsoupContentBodyPolicy());

            assertThat(service.categories())
                    .extracting(DocumentationView.Category::slug)
                    .containsExactly("start", "creation", "community", "commerce", "developers", "about")
                    .allSatisfy(slug -> assertThat(slug).doesNotContain("-"));

            assertThat(service.resolveRoute("/docs/open-api-overview")).contains("/docs/openapi");
            assertThat(service.resolveRoute("/docs/open-api-authentication")).contains("/docs/oauth");
            assertThat(service.resolveRoute("/docs/open-api-capabilities")).contains("/docs/integrations");
            assertThat(service.resolveRoute("/docs/openapi").isEmpty()).isTrue();

            assertThat(service.read("openapi").bodyHtml()).contains("/docs/reference").doesNotContain("/docs/api-reference");
            assertThat(service.read("integrations").bodyHtml()).contains("/docs/reference").doesNotContain("/docs/api-reference");

            for (String slug : ALL_DOCUMENT_SLUGS) {
                assertThat(slug).doesNotContain("-");
                DocumentationView.Detail doc = service.read(slug);
                assertThat(doc.status()).isEqualTo(DocumentationView.Status.PUBLISHED);
                assertThat(doc.bodyHtml()).contains("<h2>");

                DocumentationView.Detail edited = service.save(
                        Long.parseLong(doc.id()),
                        new DocumentationView.Write(
                                Long.parseLong(doc.categoryId()),
                                doc.slug(),
                                doc.title() + "（修订）",
                                doc.summary(),
                                doc.bodyHtml(),
                                DocumentationView.Status.PUBLISHED,
                                doc.position(),
                                doc.version()),
                        99501L);
                assertThat(edited.title()).endsWith("（修订）");
                assertThat(edited.bodyHtml()).contains("<h2>");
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
