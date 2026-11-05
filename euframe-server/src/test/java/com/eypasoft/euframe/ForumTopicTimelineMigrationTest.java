package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 关注动态给 forum.topic 补的两列在已有数据上的回填口径：先迁到 V62 播种，再继续迁移。
 * <ul>
 *   <li>V63 published_at：发布过的按 created_at 近似，从没公开过的保持 NULL；</li>
 *   <li>V65 preview_images：隐藏块外的前 9 张图，隐藏块里的一张都不能进来。</li>
 * </ul>
 */
class ForumTopicTimelineMigrationTest {
    private static final Instant CREATED = Instant.parse("2024-05-01T08:30:00.654321Z");

    @Test
    void backfillsPublicationTimesAndPreviewImagesForExistingTopics() {
        try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("62").load().migrate();
            var jdbc = new JdbcTemplate(source);
            jdbc.update("""
                    INSERT INTO identity.user_account(id, username, password, role, status, created_at, updated_at, version, token_version)
                    VALUES (9740001, 'v63-author', 'x', 'USER', 1, now(), now(), 0, 0)
                    """);
            long board = jdbc.queryForObject(
                    "INSERT INTO forum.board(slug, name) VALUES ('v63-probe', 'V63') RETURNING id", Long.class);
            Map<String, Long> topics = new LinkedHashMap<>();
            for (String status : new String[]{"PUBLISHED", "HIDDEN", "DELETED", "DRAFT", "PENDING", "REJECTED"}) {
                topics.put(status, jdbc.queryForObject("""
                        INSERT INTO forum.topic(board_id, author_id, title, content_html, status, created_at)
                        VALUES (?, 9740001, ?, '<p>正文</p>', ?, ?) RETURNING id
                        """, Long.class, board, "V63 " + status, status, Timestamp.from(CREATED)));
            }

            StringBuilder manyImages = new StringBuilder("<div data-hide=\"vip\"><img src=\"https://cdn.example/vip.png\"></div>");
            for (int index = 1; index <= 12; index++) manyImages.append("<img src=\"https://cdn.example/").append(index).append(".png\">");
            long illustrated = jdbc.queryForObject("""
                    INSERT INTO forum.topic(board_id, author_id, title, content_html, status, created_at)
                    VALUES (?, 9740001, 'V63 illustrated', ?, 'PUBLISHED', ?) RETURNING id
                    """, Long.class, board, manyImages.toString(), Timestamp.from(CREATED));

            Flyway.configure().dataSource(source).load().migrate();

            var images = jdbc.queryForList("""
                    SELECT image FROM forum.topic t, unnest(t.preview_images) WITH ORDINALITY AS x(image, position)
                    WHERE t.id = ? ORDER BY position
                    """, String.class, illustrated);
            assertThat(images).hasSize(9).startsWith("https://cdn.example/1.png").doesNotContain("https://cdn.example/vip.png");
            assertThat(jdbc.queryForObject("SELECT cardinality(preview_images) FROM forum.topic WHERE id = ?",
                    Integer.class, topics.get("PUBLISHED"))).isZero();

            for (String everPublic : new String[]{"PUBLISHED", "HIDDEN", "DELETED"}) {
                assertThat(publishedAt(jdbc, topics.get(everPublic))).as(everPublic).isEqualTo(CREATED);
            }
            for (String neverPublic : new String[]{"DRAFT", "PENDING", "REJECTED"}) {
                assertThat(publishedAt(jdbc, topics.get(neverPublic))).as(neverPublic).isNull();
            }
            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM pg_constraint
                    WHERE conrelid = 'forum.topic'::regclass AND conname = 'ck_forum_topic_published_at'
                    """, Long.class)).isEqualTo(1);
            assertThat(jdbc.queryForObject("""
                    SELECT indexdef FROM pg_indexes
                    WHERE schemaname = 'forum' AND indexname = 'idx_forum_topic_author_published'
                    """, String.class)).contains("(author_id, published_at DESC, id DESC)")
                    .contains("WHERE ((status)::text = 'PUBLISHED'::text)");
        }
    }

    private static Instant publishedAt(JdbcTemplate jdbc, long topicId) {
        Timestamp value = jdbc.queryForObject("SELECT published_at FROM forum.topic WHERE id = ?", Timestamp.class, topicId);
        return value == null ? null : value.toInstant();
    }
}
