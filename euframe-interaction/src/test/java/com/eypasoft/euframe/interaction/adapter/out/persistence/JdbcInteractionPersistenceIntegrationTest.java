package com.eypasoft.euframe.interaction.adapter.out.persistence;

import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;

class JdbcInteractionPersistenceIntegrationTest {
    private static final long ARTICLE_ID = 9_400_001L;
    private static final long USER_ID = 9_400_101L;
    private static final long REPLY_USER_ID = 9_400_102L;

    private JdbcTemplate jdbc;
    private JdbcInteractionPersistenceAdapter persistence;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        persistence = new JdbcInteractionPersistenceAdapter(new NamedParameterJdbcTemplate(dataSource));
        cleanup();
        seedUser(USER_ID, "interaction-user-");
        seedUser(REPLY_USER_ID, "interaction-reply-");
        jdbc.update("""
                INSERT INTO content.article (
                    id, author_id, article_type, status, visibility, title, body_html, published_at
                ) VALUES (?, ?, 'LITERATURE', 'PUBLISHED', 'PUBLIC', 'Interaction integration', '', CURRENT_TIMESTAMP)
                """, ARTICLE_ID, USER_ID);
        jdbc.update("INSERT INTO content.literature_article (article_id) VALUES (?)", ARTICLE_ID);
        jdbc.update("INSERT INTO content.article_stat (article_id) VALUES (?)", ARTICLE_ID);
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void keepsLikesCommentsAndCountersIdempotent() {
        assertTrue(persistence.addArticleLike(ARTICLE_ID, USER_ID));
        assertFalse(persistence.addArticleLike(ARTICLE_ID, USER_ID));
        assertTrue(persistence.isArticleLiked(ARTICLE_ID, USER_ID));
        assertEquals(1L, count("like_count"));

        var root = persistence.createComment(ARTICLE_ID, USER_ID, null, null, "Root", "<p>Root</p>", List.of());
        var reply = persistence.createComment(ARTICLE_ID, REPLY_USER_ID, root.id(), USER_ID, "Reply", "<p>Reply</p>", List.of(USER_ID));
        assertEquals(2L, count("comment_count"));
        assertTrue(persistence.isUserInThread(ARTICLE_ID, root.id(), REPLY_USER_ID));

        assertTrue(persistence.addCommentLike(ARTICLE_ID, reply.id(), USER_ID));
        assertFalse(persistence.addCommentLike(ARTICLE_ID, reply.id(), USER_ID));
        var page = persistence.findComments(ARTICLE_ID, USER_ID, null, 20, false);
        assertEquals(1, page.roots().size());
        assertEquals(1, page.roots().getFirst().children().size());
        assertTrue(page.roots().getFirst().children().getFirst().liked());
        // 提及名单要能原样读回来（bigint[] ↔ List<Long>），前端靠它把 "@昵称" 高亮成链接
        assertEquals(List.of(), page.roots().getFirst().mentionUserIds());
        assertEquals(List.of(USER_ID), page.roots().getFirst().children().getFirst().mentionUserIds());
        assertEquals(List.of(USER_ID), reply.mentionUserIds());

        assertTrue(persistence.removeCommentLike(ARTICLE_ID, reply.id(), USER_ID));
        assertFalse(persistence.removeCommentLike(ARTICLE_ID, reply.id(), USER_ID));
        assertTrue(persistence.removeArticleLike(ARTICLE_ID, USER_ID));
        assertFalse(persistence.removeArticleLike(ARTICLE_ID, USER_ID));
        assertEquals(0L, count("like_count"));
    }

    @Test
    void readsOnlyVisibleCommentsFromPublishedArticlesForUserProfile() {
        persistence.createComment(ARTICLE_ID, USER_ID, null, null, "Visible profile comment", "", List.of());
        var slice = persistence.findUserComments(USER_ID, 0, 20);

        assertEquals(1L, slice.total());
        assertEquals(1, slice.items().size());
        assertEquals(ARTICLE_ID, slice.items().getFirst().articleId());
        assertEquals("Interaction integration", slice.items().getFirst().articleTitle());
        assertEquals("LITERATURE", slice.items().getFirst().articleType());
    }

    private long count(String column) {
        return jdbc.queryForObject(
                "SELECT " + column + " FROM content.article_stat WHERE article_id = ?",
                Long.class, ARTICLE_ID
        );
    }

    private void seedUser(long userId, String prefix) {
        String username = prefix + userId;
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, username, password, role, status,
                    created_at, updated_at, version, token_version
                ) VALUES (?, ?, 'integration-test', 'USER', 1,
                          CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, userId, username);
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.article WHERE id = ?", ARTICLE_ID);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?)", USER_ID, REPLY_USER_ID);
    }
}
