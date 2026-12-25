package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Verifies database-level composite foreign keys and two-level tree hierarchy trigger guards
 * on {@code content.taxonomy_term} and {@code content.article_taxonomy}.
 */
class JdbcTaxonomyCatalogIntegrationTest {
    private static final long USER_ID = 9_900_099L;
    private static final long VIDEO_ID = 9_900_001L;
    private static final long MUSIC_ID = 9_900_002L;
    private static final long VIDEO_TERM_1 = 9_920_001L;
    private static final long VIDEO_TERM_2 = 9_920_002L;
    private static final long VIDEO_TERM_3 = 9_920_003L;
    private static final long MUSIC_TERM_1 = 9_920_004L;

    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        jdbc = new JdbcTemplate(PostgresIntegrationDatabase.dataSource());
        cleanup();
        jdbc.update("""
                INSERT INTO identity.user_account
                    (id, username, password, role, status, created_at, updated_at, version, token_version)
                VALUES (?, 'taxonomy-it', 'integration-test', 'USER', 1,
                        CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, USER_ID);
        jdbc.update("""
                INSERT INTO content.article (id, author_id, article_type, status, visibility, title, body_html)
                VALUES (?, ?, 'VIDEO', 'DRAFT', 'PUBLIC', 'Video taxonomy test', ''),
                       (?, ?, 'MUSIC', 'DRAFT', 'PUBLIC', 'Music taxonomy test', '')
                """, VIDEO_ID, USER_ID, MUSIC_ID, USER_ID);
        jdbc.update("""
                INSERT INTO content.taxonomy_term (id, article_type, term_key, name_zh, name_en)
                VALUES (?, 'VIDEO', 'it-first', 'First', 'First'),
                       (?, 'VIDEO', 'it-second', 'Second', 'Second'),
                       (?, 'VIDEO', 'it-third', 'Third', 'Third'),
                       (?, 'MUSIC', 'it-first', 'First', 'First')
                """, VIDEO_TERM_1, VIDEO_TERM_2, VIDEO_TERM_3, MUSIC_TERM_1);
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void rejectsAssignmentsAcrossArticleTypes() {
        assign(VIDEO_ID, "VIDEO", VIDEO_TERM_1);
        assertThatThrownBy(() -> assign(MUSIC_ID, "MUSIC", VIDEO_TERM_2))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> assign(VIDEO_ID, "VIDEO", MUSIC_TERM_1))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void preventsHierarchyCyclesDepthBeyondTwoLevelsAndCrossArticleTypeParents() {
        jdbc.update("UPDATE content.taxonomy_term SET parent_id = ? WHERE id = ?", VIDEO_TERM_1, VIDEO_TERM_2);
        // Self-cycle or 2-node cycle rejected
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE content.taxonomy_term SET parent_id = ? WHERE id = ?", VIDEO_TERM_2, VIDEO_TERM_1))
                .isInstanceOf(DataIntegrityViolationException.class);
        // 3rd level nesting rejected
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE content.taxonomy_term SET parent_id = ? WHERE id = ?", VIDEO_TERM_2, VIDEO_TERM_3))
                .isInstanceOf(DataIntegrityViolationException.class);
        // Cross-ArticleType parent rejected by composite FK
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE content.taxonomy_term SET parent_id = ? WHERE id = ?", MUSIC_TERM_1, VIDEO_TERM_1))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private void assign(long articleId, String articleType, long termId) {
        jdbc.update("""
                INSERT INTO content.article_taxonomy (article_id, article_type, term_id)
                VALUES (?, ?, ?)
                """, articleId, articleType, termId);
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.article_taxonomy WHERE article_id IN (?, ?)", VIDEO_ID, MUSIC_ID);
        jdbc.update("UPDATE content.taxonomy_term SET parent_id = NULL WHERE id IN (?, ?, ?, ?)",
                VIDEO_TERM_1, VIDEO_TERM_2, VIDEO_TERM_3, MUSIC_TERM_1);
        jdbc.update("DELETE FROM content.taxonomy_term WHERE id IN (?, ?, ?, ?)",
                VIDEO_TERM_1, VIDEO_TERM_2, VIDEO_TERM_3, MUSIC_TERM_1);
        jdbc.update("DELETE FROM content.article WHERE id IN (?, ?)", VIDEO_ID, MUSIC_ID);
        jdbc.update("DELETE FROM identity.user_account WHERE id = ?", USER_ID);
    }
}
