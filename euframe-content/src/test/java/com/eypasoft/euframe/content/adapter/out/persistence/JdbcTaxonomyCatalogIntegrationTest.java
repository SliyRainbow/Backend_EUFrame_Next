package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JdbcTaxonomyCatalogIntegrationTest {
    private static final long USER_ID = 9_900_099L;
    private static final long VIDEO_ID = 9_900_001L;
    private static final long MUSIC_ID = 9_900_002L;
    private static final long VIDEO_DIMENSION = 9_910_001L;
    private static final long MUSIC_DIMENSION = 9_910_002L;
    private static final long VIDEO_TERM_1 = 9_920_001L;
    private static final long VIDEO_TERM_2 = 9_920_002L;
    private static final long MUSIC_TERM_1 = 9_920_003L;
    private static final long MUSIC_TERM_2 = 9_920_004L;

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
                INSERT INTO content.taxonomy_dimension
                    (id, article_type, dimension_key, name_zh, name_en, selection_mode)
                VALUES (?, 'VIDEO', 'test-format', 'Test', 'Test', 'SINGLE'),
                       (?, 'MUSIC', 'test-genre', 'Test', 'Test', 'MULTI')
                """, VIDEO_DIMENSION, MUSIC_DIMENSION);
        jdbc.update("""
                INSERT INTO content.taxonomy_term (id, dimension_id, term_key, name_zh, name_en)
                VALUES (?, ?, 'first', 'First', 'First'), (?, ?, 'second', 'Second', 'Second'),
                       (?, ?, 'first', 'First', 'First'), (?, ?, 'second', 'Second', 'Second')
                """, VIDEO_TERM_1, VIDEO_DIMENSION, VIDEO_TERM_2, VIDEO_DIMENSION,
                MUSIC_TERM_1, MUSIC_DIMENSION, MUSIC_TERM_2, MUSIC_DIMENSION);
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void rejectsAssignmentsAcrossArticleTypesAndDimensions() {
        assign(VIDEO_ID, "VIDEO", VIDEO_DIMENSION, VIDEO_TERM_1);
        assertThatThrownBy(() -> assign(MUSIC_ID, "MUSIC", VIDEO_DIMENSION, VIDEO_TERM_2))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> assign(VIDEO_ID, "VIDEO", VIDEO_DIMENSION, MUSIC_TERM_1))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void enforcesSingleSelectionAndRejectsIncompatibleModeChanges() {
        assign(VIDEO_ID, "VIDEO", VIDEO_DIMENSION, VIDEO_TERM_1);
        assertThatThrownBy(() -> assign(VIDEO_ID, "VIDEO", VIDEO_DIMENSION, VIDEO_TERM_2))
                .isInstanceOf(DataIntegrityViolationException.class);

        assign(MUSIC_ID, "MUSIC", MUSIC_DIMENSION, MUSIC_TERM_1);
        assign(MUSIC_ID, "MUSIC", MUSIC_DIMENSION, MUSIC_TERM_2);
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE content.taxonomy_dimension SET selection_mode = 'SINGLE' WHERE id = ?", MUSIC_DIMENSION))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void preventsHierarchyCyclesAndCrossDimensionParents() {
        jdbc.update("UPDATE content.taxonomy_term SET parent_id = ? WHERE id = ?", VIDEO_TERM_1, VIDEO_TERM_2);
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE content.taxonomy_term SET parent_id = ? WHERE id = ?", VIDEO_TERM_2, VIDEO_TERM_1))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE content.taxonomy_term SET parent_id = ? WHERE id = ?", MUSIC_TERM_1, VIDEO_TERM_1))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void serializesConcurrentSingleSelectionAssignments() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> tryAssignAfter(start, VIDEO_TERM_1));
            var second = executor.submit(() -> tryAssignAfter(start, VIDEO_TERM_2));
            start.countDown();
            int successes = (first.get(10, TimeUnit.SECONDS) ? 1 : 0)
                    + (second.get(10, TimeUnit.SECONDS) ? 1 : 0);
            assertThat(successes).isEqualTo(1);
        }
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM content.article_taxonomy WHERE article_id = ?", Long.class, VIDEO_ID))
                .isEqualTo(1L);
    }

    private boolean tryAssignAfter(CountDownLatch start, long termId) throws InterruptedException {
        start.await();
        try {
            assign(VIDEO_ID, "VIDEO", VIDEO_DIMENSION, termId);
            return true;
        } catch (DataIntegrityViolationException rejected) {
            return false;
        }
    }

    private void assign(long articleId, String articleType, long dimensionId, long termId) {
        jdbc.update("""
                INSERT INTO content.article_taxonomy (article_id, article_type, dimension_id, term_id)
                VALUES (?, ?, ?, ?)
                """, articleId, articleType, dimensionId, termId);
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.article_taxonomy WHERE article_id IN (?, ?)", VIDEO_ID, MUSIC_ID);
        jdbc.update("UPDATE content.taxonomy_term SET parent_id = NULL WHERE dimension_id IN (?, ?)",
                VIDEO_DIMENSION, MUSIC_DIMENSION);
        jdbc.update("DELETE FROM content.taxonomy_term WHERE dimension_id IN (?, ?)", VIDEO_DIMENSION, MUSIC_DIMENSION);
        jdbc.update("DELETE FROM content.taxonomy_dimension WHERE id IN (?, ?)", VIDEO_DIMENSION, MUSIC_DIMENSION);
        jdbc.update("DELETE FROM content.article WHERE id IN (?, ?)", VIDEO_ID, MUSIC_ID);
        jdbc.update("DELETE FROM identity.user_account WHERE id = ?", USER_ID);
    }
}
