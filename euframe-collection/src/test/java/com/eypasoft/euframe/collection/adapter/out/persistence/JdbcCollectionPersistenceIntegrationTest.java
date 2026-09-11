package com.eypasoft.euframe.collection.adapter.out.persistence;

import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JdbcCollectionPersistenceIntegrationTest {
    private static final long ARTICLE_ID = 9_500_001L;
    private static final long USER_ID = 9_500_101L;

    private JdbcTemplate jdbc;
    private JdbcCollectionPersistenceAdapter persistence;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        persistence = new JdbcCollectionPersistenceAdapter(new NamedParameterJdbcTemplate(dataSource));
        cleanup();
        String username = "collection-user-" + USER_ID;
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, username, password, role, status,
                    created_at, updated_at, version, token_version
                ) VALUES (?, ?, 'integration-test', 'USER', 1,
                          CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, USER_ID, username);
        jdbc.update("""
                INSERT INTO content.article (
                    id, author_id, article_type, status, visibility, title, body_html, published_at
                ) VALUES (?, ?, 'LITERATURE', 'PUBLISHED', 'PUBLIC', 'Collection integration', '', CURRENT_TIMESTAMP)
                """, ARTICLE_ID, USER_ID);
        jdbc.update("INSERT INTO content.literature_article (article_id) VALUES (?)", ARTICLE_ID);
        jdbc.update("INSERT INTO content.article_stat (article_id) VALUES (?)", ARTICLE_ID);
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void createsOneDefaultCollectionAndKeepsFavoriteCountIdempotent() {
        assertTrue(persistence.addToDefaultCollection(ARTICLE_ID, USER_ID));
        assertFalse(persistence.addToDefaultCollection(ARTICLE_ID, USER_ID));
        assertTrue(persistence.isInDefaultCollection(ARTICLE_ID, USER_ID));
        assertEquals(1L, favoriteCount());
        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM collection.user_collection WHERE owner_id = ? AND is_default",
                Integer.class, USER_ID
        ));

        assertTrue(persistence.removeFromDefaultCollection(ARTICLE_ID, USER_ID));
        assertFalse(persistence.removeFromDefaultCollection(ARTICLE_ID, USER_ID));
        assertFalse(persistence.isInDefaultCollection(ARTICLE_ID, USER_ID));
        assertEquals(0L, favoriteCount());
    }

    private long favoriteCount() {
        return jdbc.queryForObject(
                "SELECT favorite_count FROM content.article_stat WHERE article_id = ?",
                Long.class, ARTICLE_ID
        );
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.article WHERE id = ?", ARTICLE_ID);
        jdbc.update("DELETE FROM collection.user_collection WHERE owner_id = ?", USER_ID);
        jdbc.update("DELETE FROM identity.user_account WHERE id = ?", USER_ID);
    }
}
