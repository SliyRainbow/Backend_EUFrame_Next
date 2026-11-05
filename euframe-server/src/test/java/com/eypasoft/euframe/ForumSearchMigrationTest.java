package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;

import db.migration.V42__forum_public_search_text;
import org.junit.jupiter.api.Test;
import org.flywaydb.core.api.migration.Context;
import org.testcontainers.containers.PostgreSQLContainer;
import java.sql.DriverManager;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ForumSearchMigrationTest {
    @Test
    void backfillExcludesNestedHiddenHtmlAndDecodesEntities() throws Exception {
        try (var postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            try (var connection = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                 var sql = connection.createStatement()) {
                sql.execute("CREATE SCHEMA forum");
                sql.execute("CREATE TABLE forum.topic(id bigint PRIMARY KEY, content_html text NOT NULL)");
                sql.execute("INSERT INTO forum.topic VALUES (1, '<p>A &amp; B</p><div data-hide=\"reply\">secret<div>nested</div></div><p>C</p>')");
                connection.setAutoCommit(false);
                Context context = mock(Context.class);
                when(context.getConnection()).thenReturn(connection);
                new V42__forum_public_search_text().migrate(context);
                connection.commit();
                try (var result = sql.executeQuery("SELECT search_text FROM forum.topic")) {
                    assertThat(result.next()).isTrue();
                    assertThat(result.getString(1)).isEqualTo("A & B C");
                }
            }
        }
    }
}
