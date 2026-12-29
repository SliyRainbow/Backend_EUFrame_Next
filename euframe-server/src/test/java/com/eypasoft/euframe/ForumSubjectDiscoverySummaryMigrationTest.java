package com.eypasoft.euframe;

import com.eypasoft.euframe.forum.adapter.out.persistence.JdbcForumSubjectReader;
import com.eypasoft.euframe.forum.application.port.in.ForumSubjectUseCase.Subject;
import com.eypasoft.euframe.testsupport.PostgresTestImage;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ForumSubjectDiscoverySummaryMigrationTest {

    @Test
    void migrationBackfillsAllTiersAndDiscoverAvoidsScanningTopics() {
        try (var postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            var source = new DriverManagerDataSource(
                    postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("169").load().migrate();

            var jdbc = new JdbcTemplate(source);
            jdbc.update("""
                    INSERT INTO identity.user_account(id, username, password, role, status, created_at, updated_at)
                    VALUES (9001, 'summary-author', 'x', 'USER', 1, now(), now()),
                           (9002, 'summary-banned', 'x', 'USER', 0, now(), now())
                    """);
            long publicBoard = jdbc.queryForObject(
                    "INSERT INTO forum.board(slug, name, view_access) VALUES ('sum-pub', 'Public', 'PUBLIC') RETURNING id",
                    Long.class);
            long signinBoard = jdbc.queryForObject(
                    "INSERT INTO forum.board(slug, name, view_access) VALUES ('sum-sin', 'SignIn', 'SIGNIN') RETURNING id",
                    Long.class);
            long vipBoard = jdbc.queryForObject(
                    "INSERT INTO forum.board(slug, name, view_access) VALUES ('sum-vip', 'Vip', 'VIP') RETURNING id",
                    Long.class);

            long pubSubject = jdbc.queryForObject(
                    "INSERT INTO forum.tag(kind, name) VALUES ('TOPIC', 'summary-public') RETURNING id",
                    Long.class);
            long signinSubject = jdbc.queryForObject(
                    "INSERT INTO forum.tag(kind, name) VALUES ('TOPIC', 'summary-signin') RETURNING id",
                    Long.class);
            long vipSubject = jdbc.queryForObject(
                    "INSERT INTO forum.tag(kind, name) VALUES ('TOPIC', 'summary-vip') RETURNING id",
                    Long.class);
            long pinnedZeroPost = jdbc.queryForObject(
                    "INSERT INTO forum.tag(kind, name, pinned) VALUES ('TOPIC', 'summary-pinned', true) RETURNING id",
                    Long.class);

            // Seed enough topics so the planner has realistic table statistics.
            jdbc.update("""
                    WITH inserted AS (
                        INSERT INTO forum.topic(board_id, author_id, title, content_html, status, hot_score, published_at)
                        SELECT ?, 9001, 'Public topic ' || n, '<p>Body</p>', 'PUBLISHED', n % 50, now()
                        FROM generate_series(1, 500) n
                        RETURNING id
                    )
                    INSERT INTO forum.topic_tag(topic_id, tag_id)
                    SELECT id, ? FROM inserted
                    """, publicBoard, pubSubject);
            // Banned author and draft topics must be excluded by the backfill.
            jdbc.update("""
                    WITH inserted AS (
                        INSERT INTO forum.topic(board_id, author_id, title, content_html, status, hot_score, published_at)
                        VALUES (?, 9002, 'Banned post', '<p>Body</p>', 'PUBLISHED', 999, now()),
                               (?, 9001, 'Draft post', '<p>Body</p>', 'DRAFT', 999, NULL)
                        RETURNING id
                    )
                    INSERT INTO forum.topic_tag(topic_id, tag_id)
                    SELECT id, ? FROM inserted
                    """, publicBoard, publicBoard, pubSubject);
            jdbc.update("""
                    WITH inserted AS (
                        INSERT INTO forum.topic(board_id, author_id, title, content_html, status, hot_score, published_at)
                        VALUES (?, 9001, 'SignIn post', '<p>Body</p>', 'PUBLISHED', 300, now())
                        RETURNING id
                    )
                    INSERT INTO forum.topic_tag(topic_id, tag_id)
                    SELECT id, ? FROM inserted
                    """, signinBoard, signinSubject);
            jdbc.update("""
                    WITH inserted AS (
                        INSERT INTO forum.topic(board_id, author_id, title, content_html, status, hot_score, published_at)
                        VALUES (?, 9001, 'Vip post', '<p>Body</p>', 'PUBLISHED', 400, now())
                        RETURNING id
                    )
                    INSERT INTO forum.topic_tag(topic_id, tag_id)
                    SELECT id, ? FROM inserted
                    """, vipBoard, vipSubject);

            // Apply V171 migration and verify backfill results.
            Flyway.configure().dataSource(source).load().migrate();
            jdbc.execute("ANALYZE forum.tag");
            jdbc.execute("ANALYZE forum.subject_discovery_summary");

            var reader = new JdbcForumSubjectReader(new NamedParameterJdbcTemplate(source));
            assertThat(reader.discover("summary-", 8, null, false)).containsExactly(
                    new Subject(Long.toString(pinnedZeroPost), "summary-pinned", 0, true),
                    new Subject(Long.toString(pubSubject), "summary-public", 500, false)
            );
            assertThat(reader.discover("summary-", 8, 9001L, false)).containsExactly(
                    new Subject(Long.toString(pinnedZeroPost), "summary-pinned", 0, true),
                    new Subject(Long.toString(pubSubject), "summary-public", 500, false),
                    new Subject(Long.toString(signinSubject), "summary-signin", 1, false)
            );
            assertThat(reader.discover("summary-", 8, 9001L, true)).containsExactly(
                    new Subject(Long.toString(pinnedZeroPost), "summary-pinned", 0, true),
                    new Subject(Long.toString(pubSubject), "summary-public", 500, false),
                    new Subject(Long.toString(vipSubject), "summary-vip", 1, false),
                    new Subject(Long.toString(signinSubject), "summary-signin", 1, false)
            );

            // Verify EXPLAIN (ANALYZE, BUFFERS) for unfiltered discovery and keyword search does not scan forum.topic or forum.topic_tag.
            List<String> unfilteredPlan = jdbc.queryForList("""
                    EXPLAIN (ANALYZE, BUFFERS)
                    SELECT g.id, g.name, g.pinned, COALESCE(s.post_count, 0) AS post_count
                    FROM forum.tag g
                    LEFT JOIN forum.subject_discovery_summary s
                           ON s.tag_id = g.id AND s.visibility_tier = 'PUBLIC'
                    WHERE g.kind = 'TOPIC'
                      AND (g.pinned OR s.post_count > 0)
                    ORDER BY g.pinned DESC,
                             COALESCE(s.hot_score_sum, 0) DESC,
                             COALESCE(s.post_count, 0) DESC,
                             s.last_reply_at DESC NULLS LAST,
                             g.id DESC
                    LIMIT 8
                    """, String.class);
            assertPlanDoesNotScanTopics("unfiltered discover", unfilteredPlan);

            List<String> keywordPlan = jdbc.queryForList("""
                    EXPLAIN (ANALYZE, BUFFERS)
                    SELECT g.id, g.name, g.pinned, COALESCE(s.post_count, 0) AS post_count
                    FROM forum.tag g
                    LEFT JOIN forum.subject_discovery_summary s
                           ON s.tag_id = g.id AND s.visibility_tier = 'PUBLIC'
                    WHERE g.kind = 'TOPIC'
                      AND (g.pinned OR s.post_count > 0)
                      AND g.name ILIKE '%summary-pub%' ESCAPE '\\'
                    ORDER BY CASE WHEN g.name = 'summary-pub' THEN 0 ELSE 1 END,
                             g.pinned DESC,
                             COALESCE(s.hot_score_sum, 0) DESC,
                             COALESCE(s.post_count, 0) DESC,
                             s.last_reply_at DESC NULLS LAST,
                             g.id DESC
                    LIMIT 8
                    """, String.class);
            assertPlanDoesNotScanTopics("keyword discover", keywordPlan);
        }
    }

    private static void assertPlanDoesNotScanTopics(String label, List<String> plan) {
        String joined = String.join("\n", plan);
        assertThat(joined)
                .as("%s should read forum.subject_discovery_summary. Plan:\n%s", label, joined)
                .contains("subject_discovery_summary");
        assertThat(plan)
                .as("%s must not scan forum.topic or forum.topic_tag. Plan:\n%s", label, joined)
                .noneMatch(line -> line.contains(" on topic ") || line.contains(" on topic_tag ")
                        || line.contains("forum.topic") || line.contains("topic_tag"));
    }
}
