package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

class ForumSubjectSearchMigrationTest {
    @Test
    void searchIndexPreservesLabelsAndReducesTheCandidateScan() {
        try (var postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("128").load().migrate();
            var jdbc = new JdbcTemplate(source);
            jdbc.update("INSERT INTO forum.tag(kind,name) SELECT 'TOPIC','subject-probe-'||lpad(n::text,5,'0') FROM generate_series(1,12000) n");
            jdbc.execute("ANALYZE forum.tag");
            String query = "SELECT id FROM forum.tag WHERE kind='TOPIC' AND name ILIKE '%probe-11999%'";
            var before = jdbc.queryForList(query);
            var beforePlan = jdbc.queryForList("EXPLAIN (ANALYZE, BUFFERS) " + query, String.class);
            Flyway.configure().dataSource(source).load().migrate();
            jdbc.execute("ANALYZE forum.tag");
            var afterPlan = jdbc.queryForList("EXPLAIN (ANALYZE, BUFFERS) " + query, String.class);
            assertThat(jdbc.queryForList(query)).isEqualTo(before);
            assertThat(beforePlan).noneMatch(line -> line.contains("idx_forum_subject_name_search")
                    || line.contains("idx_forum_tag_name_trgm"));
            assertThat(afterPlan).anyMatch(line -> line.contains("idx_forum_subject_name_search")
                    || line.contains("idx_forum_tag_name_trgm"));
            assertThat(jdbc.queryForObject("SELECT count(*) FROM forum.tag WHERE kind='TOPIC'", Long.class)).isEqualTo(12000);
        }
    }
}
