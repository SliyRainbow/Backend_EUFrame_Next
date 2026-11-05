package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * V80 把老文学作品的正文变成第 1 章：先迁到 V79 播种老结构（正文在作品上、插图登记为作品的 BODY_IMAGE），再继续迁移。
 * V81 去掉按章审核、章节并入作品：接着迁到最新，看章节、字数、插图与审核记录怎么收进作品。
 */
class LiteratureChapterMigrationTest {
    private static final long AUTHOR = 9_881_001L;
    private static final long REVIEWER = 9_881_002L;
    private static final long PUBLISHED = 9_881_101L;
    private static final long IN_REVIEW = 9_881_102L;
    private static final long EMPTY_DRAFT = 9_881_103L;
    private static final long ODD_PROJECTION = 9_881_104L;
    private static final long IMAGE = 9_881_201L;

    @Test
    void turnsEachLegacyBodyIntoTheFirstChapterKeepingTotalsImagesAndSearch() {
        try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("79").load().migrate();
            var jdbc = new JdbcTemplate(source);
            for (long user : new long[]{AUTHOR, REVIEWER}) {
                jdbc.update("""
                        INSERT INTO identity.user_account(id, username, password, role, status, created_at, updated_at, version, token_version)
                        VALUES (?, ?, 'x', 'USER', 1, now(), now(), 0, 0)
                        """, user, "v80-" + user);
            }
            jdbc.update("""
                    INSERT INTO content.media_asset (id, owner_id, storage_provider, bucket_name, storage_key, original_filename,
                        media_kind, mime_type, byte_size, sha256, status)
                    VALUES (?, ?, 'S3', 'content', 'v80/image.png', 'image.png', 'IMAGE', 'image/png', 1, ?, 'READY')
                    """, IMAGE, AUTHOR, "a".repeat(64));
            String body = "<p>第一段</p><p><img src=\"/api/content/media-assets/" + IMAGE + "/content\"></p>";
            work(jdbc, PUBLISHED, "PUBLISHED", "老作品", "简介", body, "老作品\n简介\n第一段", 700, 2);
            jdbc.update("INSERT INTO content.article_asset (article_id, asset_id, asset_role, position) VALUES (?, ?, 'BODY_IMAGE', 0)",
                    PUBLISHED, IMAGE);
            work(jdbc, IN_REVIEW, "IN_REVIEW", "在审作品", null, "<p>待审正文</p>", "在审作品\n\n待审正文", 4, 1);
            work(jdbc, EMPTY_DRAFT, "DRAFT", "空草稿", null, "", "空草稿\n\n", 0, 0);
            work(jdbc, ODD_PROJECTION, "PUBLISHED", "旧投影", null, "<p>正文</p>", "格式不对的投影", 2, 1);

            Flyway.configure().dataSource(source).target("80").load().migrate();

            Map<String, Object> first = jdbc.queryForMap(
                    "SELECT * FROM content.literature_chapter WHERE article_id = ?", PUBLISHED);
            assertThat(first).containsEntry("position", 0).containsEntry("title", "老作品").containsEntry("body_html", body)
                    .containsEntry("status", "PUBLISHED").containsEntry("word_count", 700)
                    .containsEntry("search_text", "老作品\n第一段");
            assertThat(first.get("published_at")).isNotNull();
            assertThat(jdbc.queryForMap("SELECT word_count, reading_minutes FROM content.literature_article WHERE article_id = ?", PUBLISHED))
                    .containsEntry("word_count", 700).containsEntry("reading_minutes", 2);
            assertThat(jdbc.queryForMap("SELECT body_html, search_text, version FROM content.article WHERE id = ?", PUBLISHED))
                    .containsEntry("body_html", "").containsEntry("search_text", "老作品\n简介\n").containsEntry("version", 1L);

            // 插图跟着正文挪到第 1 章，读者照样能按注册表访问
            long chapterId = (Long) first.get("id");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM content.article_asset WHERE article_id = ? AND asset_role = 'BODY_IMAGE'",
                    Long.class, PUBLISHED)).isZero();
            assertThat(jdbc.queryForMap("""
                    SELECT role, source_kind, source_id FROM content.article_media WHERE article_id = ? AND asset_id = ?
                    """, PUBLISHED, IMAGE)).containsEntry("role", "BODY_IMAGE")
                    .containsEntry("source_kind", "LITERATURE_CHAPTER_IMAGE").containsEntry("source_id", chapterId);

            assertThat(jdbc.queryForObject("SELECT status FROM content.literature_chapter WHERE article_id = ?", String.class, IN_REVIEW))
                    .isEqualTo("IN_REVIEW");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM content.literature_chapter WHERE article_id = ?", Long.class, EMPTY_DRAFT))
                    .isZero();
            assertThat(jdbc.queryForObject("SELECT search_text FROM content.literature_chapter WHERE article_id = ?", String.class, ODD_PROJECTION))
                    .isEqualTo("旧投影\n");

            // 审核记录：章节的记录要带章节标题，作品的记录不能带
            jdbc.update("""
                    INSERT INTO content.article_review_event (article_id, reviewer_id, action, from_status, to_status, target, chapter_id, chapter_title)
                    VALUES (?, ?, 'APPROVE', 'IN_REVIEW', 'PUBLISHED', 'CHAPTER', ?, '老作品')
                    """, PUBLISHED, REVIEWER, chapterId);
            assertThatThrownBy(() -> jdbc.update("""
                    INSERT INTO content.article_review_event (article_id, reviewer_id, action, from_status, to_status, chapter_title)
                    VALUES (?, ?, 'APPROVE', 'IN_REVIEW', 'PUBLISHED', '不该有')
                    """, PUBLISHED, REVIEWER)).isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> jdbc.update("""
                    INSERT INTO content.literature_chapter_revision (chapter_id, title, body_html, status)
                    VALUES (?, '修改稿', '', 'PUBLISHED')
                    """, chapterId)).isInstanceOf(DataIntegrityViolationException.class);

            // ---- V81：章节并入作品，按章审核的痕迹收进作品 ----
            long draftChapter = jdbc.queryForObject(
                    "SELECT id FROM content.literature_chapter WHERE article_id = ?", Long.class, IN_REVIEW);
            jdbc.update("INSERT INTO content.literature_chapter_image (chapter_id, asset_id, position) VALUES (?, ?, 0)",
                    draftChapter, IMAGE);
            Flyway.configure().dataSource(source).load().migrate();

            assertThat(jdbc.queryForList("""
                    SELECT column_name FROM information_schema.columns
                    WHERE table_schema = 'content' AND table_name = 'literature_chapter'
                    """, String.class)).doesNotContain("status", "rejection_reason", "idempotency_key", "version");
            assertThat(jdbc.queryForObject("SELECT to_regclass('content.literature_chapter_revision')", String.class)).isNull();
            // 在审作品的章节原样留在作品里；字数改按全部章节汇总，插图不论作品发布与否都登记
            assertThat(jdbc.queryForMap("SELECT word_count, reading_minutes FROM content.literature_article WHERE article_id = ?", IN_REVIEW))
                    .containsEntry("word_count", 4).containsEntry("reading_minutes", 1);
            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM content.article_media
                    WHERE article_id = ? AND asset_id = ? AND source_kind = 'LITERATURE_CHAPTER_IMAGE'
                    """, Long.class, IN_REVIEW, IMAGE)).isEqualTo(1L);
            assertThat(jdbc.queryForObject("SELECT published_at FROM content.literature_chapter WHERE article_id = ?",
                    java.sql.Timestamp.class, IN_REVIEW)).isNull();
            // 章节审核记录并进作品的记录，章节标题记进内部说明
            assertThat(jdbc.queryForMap("SELECT target, internal_note FROM content.article_review_event WHERE article_id = ?", PUBLISHED))
                    .containsEntry("target", "ARTICLE").containsEntry("internal_note", "按章审核（旧版）：老作品");
            // 修订稿一部作品至多一份，没有「已发布」状态
            assertThatThrownBy(() -> jdbc.update("""
                    INSERT INTO content.article_revision (article_id, status, content) VALUES (?, 'PUBLISHED', '{}')
                    """, PUBLISHED)).isInstanceOf(DataIntegrityViolationException.class);
            jdbc.update("INSERT INTO content.article_revision (article_id, status, content) VALUES (?, 'DRAFT', '{}')", PUBLISHED);
            assertThatThrownBy(() -> jdbc.update("""
                    INSERT INTO content.article_revision (article_id, status, content) VALUES (?, 'DRAFT', '{}')
                    """, PUBLISHED)).isInstanceOf(DataIntegrityViolationException.class);
        }
    }

    /**
     * 已发布作品里还没发布的章节是作者没送审的稿子：并入作品会不经审核就公开，丢掉又会丢稿，V81 宁可中止也不猜。
     */
    @Test
    void refusesToFoldUnpublishedChaptersIntoAPublishedWork() {
        try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("80").load().migrate();
            var jdbc = new JdbcTemplate(source);
            jdbc.update("""
                    INSERT INTO identity.user_account(id, username, password, role, status, created_at, updated_at, version, token_version)
                    VALUES (?, 'v81-author', 'x', 'USER', 1, now(), now(), 0, 0)
                    """, AUTHOR);
            work(jdbc, PUBLISHED, "PUBLISHED", "连载", null, "", "连载\n\n", 0, 0);
            jdbc.update("""
                    INSERT INTO content.literature_chapter (article_id, position, title, body_html, status)
                    VALUES (?, 0, '还没送审的一章', '<p>草稿</p>', 'DRAFT')
                    """, PUBLISHED);

            assertThatThrownBy(() -> Flyway.configure().dataSource(source).load().migrate())
                    .hasStackTraceContaining("V81");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM content.literature_chapter WHERE article_id = ?", Long.class, PUBLISHED))
                    .isEqualTo(1L);
        }
    }

    private static void work(JdbcTemplate jdbc, long id, String status, String title, String summary, String body,
                             String searchText, int words, int minutes) {
        jdbc.update("""
                INSERT INTO content.article (id, author_id, article_type, status, visibility, title, summary, body_html,
                                             search_text, published_at)
                VALUES (?, ?, 'LITERATURE', ?, 'PUBLIC', ?, ?, ?, ?, CASE WHEN ? = 'PUBLISHED' THEN now() END)
                """, id, AUTHOR, status, title, summary, body, searchText, status);
        jdbc.update("INSERT INTO content.literature_article (article_id, word_count, reading_minutes) VALUES (?, ?, ?)",
                id, words, minutes);
    }
}
