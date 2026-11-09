package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

class AuthorArticleIndexMigrationTest {
    @Test
    void authorPaginationUsesOrderedIndexWhileAllDeletedReferencesRemainCovered() {
        try (var postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("110").load().migrate();
            var jdbc = new JdbcTemplate(source);
            jdbc.update("""
                    INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at)
                    VALUES(99201,'ordered-author','x','USER',1,now(),now()),
                          (99202,'other-ordered-author','x','USER',1,now(),now())
                    """);
            jdbc.update("""
                    INSERT INTO content.article(author_id,article_type,status,visibility,title,created_at,updated_at,deleted_at)
                    SELECT 99201+(n%2),'VIDEO','DRAFT','PUBLIC','Work '||n,
                           now()-n*interval '1 minute',now(),CASE WHEN n%5=0 THEN now() END
                    FROM generate_series(1,10000) n
                    """);
            jdbc.execute("ANALYZE content.article");
            String query = "SELECT id,title,created_at FROM content.article WHERE author_id=99201 AND deleted_at IS NULL"
                    + " ORDER BY created_at DESC,id DESC LIMIT 20";
            var expected = jdbc.queryForList(query);
            String before = String.join("\n", jdbc.queryForList("EXPLAIN " + query, String.class));
            assertThat(before).contains("Sort");

            Flyway.configure().dataSource(source).load().migrate();
            String after = String.join("\n", jdbc.queryForList("EXPLAIN (ANALYZE,BUFFERS) " + query, String.class));
            assertThat(after).contains("Index Scan using idx_article_author_latest").doesNotContain("Sort");
            assertThat(jdbc.queryForList(query)).isEqualTo(expected);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM content.article WHERE author_id=99201", Long.class)).isEqualTo(5000);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM content.article WHERE author_id=99201 AND deleted_at IS NOT NULL",
                    Long.class)).isEqualTo(1000);
        }
    }
}
