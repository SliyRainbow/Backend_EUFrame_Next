package com.eypasoft.euframe;

import com.eypasoft.euframe.content.adapter.out.persistence.JdbcDocumentationStore;
import com.eypasoft.euframe.content.adapter.out.sanitization.JsoupContentBodyPolicy;
import com.eypasoft.euframe.content.adapter.out.sanitization.JsoupRichTextSanitizer;
import com.eypasoft.euframe.content.application.command.DocumentationService;
import com.eypasoft.euframe.content.application.query.DocumentationView;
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
 * 验证 V153 迁移在已有管理员账号的环境自动写入「开发者与开放接口」分类及三篇开放 API 文档，
 * 且所有预置正文在后台文档编辑器经富文本净化器重新编辑保存后仍保持完整结构。
 */
class OpenApiDocumentationMigrationTest {

    @Test
    void seedsEditableOpenApiGuidesAndPreservesStructureAcrossAdminEdits() throws Exception {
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

            migrate(postgres, "153");

            var dataSource = new DriverManagerDataSource(
                    postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            var service = new DocumentationService(
                    new JdbcDocumentationStore(new NamedParameterJdbcTemplate(dataSource)),
                    new JsoupRichTextSanitizer(),
                    new JsoupContentBodyPolicy());

            assertThat(service.categories())
                    .extracting(DocumentationView.Category::slug)
                    .contains("developers");

            for (String slug : List.of("open-api-overview", "open-api-authentication", "open-api-capabilities")) {
                DocumentationView.Detail doc = service.read(slug);
                assertThat(doc.status()).isEqualTo(DocumentationView.Status.PUBLISHED);
                assertThat(doc.bodyHtml()).contains("<h2>").contains("<code>");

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
                assertThat(edited.bodyHtml()).contains("<h2>").contains("<code>");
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
