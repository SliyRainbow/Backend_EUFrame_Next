package com.eypasoft.euframe.engagement.interaction.adapter.out.persistence;

import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class JdbcArticleParticipationQueryIntegrationTest {
    private static final long AUTHOR = 9_420_101L;
    private static final long VIEWER = 9_420_102L;
    private static final long OTHER_USER = 9_420_103L;

    private static final long ARTICLE_VISIBLE_ROOT = 9_420_001L;
    private static final long ARTICLE_VISIBLE_REPLY = 9_420_002L;
    private static final long ARTICLE_HIDDEN_ROOT_PARENT = 9_420_003L;
    private static final long ARTICLE_HIDDEN_COMMENT = 9_420_004L;
    private static final long ARTICLE_OTHER_USER_ONLY = 9_420_005L;

    private JdbcTemplate jdbc;
    private JdbcArticleParticipationQuery query;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        query = new JdbcArticleParticipationQuery(new NamedParameterJdbcTemplate(dataSource));
        cleanup();
        for (long userId : List.of(AUTHOR, VIEWER, OTHER_USER)) {
            jdbc.update("""
                    INSERT INTO identity.user_account (id, username, password, role, status,
                                                       created_at, updated_at, version, token_version)
                    VALUES (?, ?, 'integration-test', 'USER', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                    """, userId, "participation-user-" + userId);
        }
        for (long articleId : List.of(
                ARTICLE_VISIBLE_ROOT,
                ARTICLE_VISIBLE_REPLY,
                ARTICLE_HIDDEN_ROOT_PARENT,
                ARTICLE_HIDDEN_COMMENT,
                ARTICLE_OTHER_USER_ONLY)) {
            jdbc.update("""
                    INSERT INTO content.article (id, author_id, article_type, status, visibility, title, body_html, published_at)
                    VALUES (?, ?, 'LITERATURE', 'PUBLISHED', 'PUBLIC', 'Participation test', '', CURRENT_TIMESTAMP)
                    """, articleId, AUTHOR);
        }

        // 1. Direct visible root comment by VIEWER
        insertComment(ARTICLE_VISIBLE_ROOT, VIEWER, null, "VISIBLE");

        // 2. Visible reply by VIEWER under a visible root comment by OTHER_USER
        long visibleRootId = insertComment(ARTICLE_VISIBLE_REPLY, OTHER_USER, null, "VISIBLE");
        insertComment(ARTICLE_VISIBLE_REPLY, VIEWER, visibleRootId, "VISIBLE");

        // 3. Visible reply by VIEWER under a HIDDEN root comment -> should NOT qualify
        long hiddenRootId = insertComment(ARTICLE_HIDDEN_ROOT_PARENT, OTHER_USER, null, "HIDDEN");
        insertComment(ARTICLE_HIDDEN_ROOT_PARENT, VIEWER, hiddenRootId, "VISIBLE");

        // 4. Hidden root comment by VIEWER -> should NOT qualify
        insertComment(ARTICLE_HIDDEN_COMMENT, VIEWER, null, "HIDDEN");

        // 5. Visible root comment by OTHER_USER only -> should NOT qualify for VIEWER
        insertComment(ARTICLE_OTHER_USER_ONLY, OTHER_USER, null, "VISIBLE");
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void commentedArticleIdsMatchesVisibleRootAndVisibleParentSemanticsInOneBatch() {
        List<Long> allArticles = List.of(
                ARTICLE_VISIBLE_ROOT,
                ARTICLE_VISIBLE_REPLY,
                ARTICLE_VISIBLE_ROOT,
                ARTICLE_HIDDEN_ROOT_PARENT,
                ARTICLE_HIDDEN_COMMENT,
                ARTICLE_OTHER_USER_ONLY);

        assertThat(query.commentedArticleIds(allArticles, VIEWER))
                .containsExactlyInAnyOrder(ARTICLE_VISIBLE_ROOT, ARTICLE_VISIBLE_REPLY);
        assertThat(query.commentedArticleIds(allArticles, OTHER_USER))
                .containsExactlyInAnyOrder(ARTICLE_VISIBLE_REPLY, ARTICLE_OTHER_USER_ONLY);

        assertThat(query.hasVisibleComment(ARTICLE_VISIBLE_ROOT, VIEWER)).isTrue();
        assertThat(query.hasVisibleComment(ARTICLE_VISIBLE_REPLY, VIEWER)).isTrue();
        assertThat(query.hasVisibleComment(ARTICLE_HIDDEN_ROOT_PARENT, VIEWER)).isFalse();
        assertThat(query.hasVisibleComment(ARTICLE_HIDDEN_COMMENT, VIEWER)).isFalse();
        assertThat(query.hasVisibleComment(ARTICLE_OTHER_USER_ONLY, VIEWER)).isFalse();
    }

    @Test
    void commentedArticleIdsReturnsEmptyForEmptyOrInvalidInputs() {
        assertThat(query.commentedArticleIds(null, VIEWER)).isEmpty();
        assertThat(query.commentedArticleIds(List.of(), VIEWER)).isEmpty();
        assertThat(query.commentedArticleIds(Arrays.asList(null, 0L, -5L), VIEWER)).isEmpty();
        assertThat(query.commentedArticleIds(List.of(ARTICLE_VISIBLE_ROOT), 0L)).isEmpty();
        assertThat(query.commentedArticleIds(List.of(ARTICLE_VISIBLE_ROOT), -1L)).isEmpty();
    }

    private long insertComment(long articleId, long userId, Long parentId, String status) {
        return jdbc.queryForObject("""
                INSERT INTO interaction.comment (article_id, user_id, parent_id, content_text, status, created_at, updated_at)
                VALUES (?, ?, ?, 'participation-test', ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                RETURNING id
                """, Long.class, articleId, userId, parentId, status);
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.article WHERE author_id = ?", AUTHOR);
        for (long userId : List.of(AUTHOR, VIEWER, OTHER_USER)) {
            jdbc.update("DELETE FROM identity.user_account WHERE id = ?", userId);
        }
    }
}
