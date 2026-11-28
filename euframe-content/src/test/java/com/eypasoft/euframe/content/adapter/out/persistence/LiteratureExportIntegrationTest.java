package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import java.util.List;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LiteratureExportIntegrationTest {
    private static final long OWNER = 9_941_001L;
    private static final long ARTICLE = 9_941_201L;
    private JdbcTemplate jdbc;
    private JdbcLiteratureExportReader reader;

    @BeforeEach
    void setUp() {
        var source = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(source);
        reader = new JdbcLiteratureExportReader(new NamedParameterJdbcTemplate(source));
        cleanup();
        jdbc.update("""
                INSERT INTO identity.user_account(id, username, password, role, status, created_at, updated_at)
                VALUES (?, 'ebook-export-test', 'test', 'USER', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, OWNER);
        jdbc.update("""
                INSERT INTO content.article(id, author_id, article_type, status, title, published_at)
                VALUES (?, ?, 'LITERATURE', 'PUBLISHED', '中文书名', CURRENT_TIMESTAMP)
                """, ARTICLE, OWNER);
        jdbc.update("INSERT INTO content.literature_article(article_id, word_count, reading_minutes) VALUES (?, 4, 1)", ARTICLE);
        jdbc.update("""
                INSERT INTO content.literature_chapter(id, article_id, position, title, body_html)
                VALUES (?, ?, 2, '第二章', '<p>第二章正文</p>'), (?, ?, 1, '第一章', '<p>第一章正文</p>')
                """, ARTICLE + 10, ARTICLE, ARTICLE + 11, ARTICLE);
        jdbc.update("""
                INSERT INTO content.article_revision(article_id, status, content)
                VALUES (?, 'DRAFT', '{"title":"未发布内容","bodyHtml":"秘密草稿"}'::jsonb)
                """, ARTICLE);
    }

    @AfterEach
    void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.article WHERE id = ?", ARTICLE);
        jdbc.update("DELETE FROM identity.user_account WHERE id = ?", OWNER);
    }

    @Test
    void exportsPublishedChaptersInReadingOrderWithoutRevisionText() {
        var book = reader.read(ARTICLE, null, ContentRating.GENERAL, 1024).orElseThrow();
        assertEquals("中文书名", book.title());
        assertEquals(List.of("第一章", "第二章"), book.chapters().stream().map(chapter -> chapter.title()).toList());
        assertTrue(book.chapters().stream().noneMatch(chapter -> chapter.bodyHtml().contains("秘密草稿")));
        jdbc.update("UPDATE content.article SET visibility = 'UNLISTED' WHERE id = ?", ARTICLE);
        assertTrue(reader.read(ARTICLE, null, ContentRating.GENERAL, 1024).isPresent());
    }

    @Test
    void hidesDraftsPrivateWorksDeletedWorksAndBannedAuthors() {
        for (String update : List.of("status = 'DRAFT'", "visibility = 'PRIVATE'", "deleted_at = CURRENT_TIMESTAMP")) {
            jdbc.update("UPDATE content.article SET " + update + " WHERE id = ?", ARTICLE);
            assertTrue(reader.read(ARTICLE, OWNER, ContentRating.ADULT, 1024).isEmpty());
            jdbc.update("UPDATE content.article SET status = 'PUBLISHED', visibility = 'PUBLIC', deleted_at = NULL WHERE id = ?", ARTICLE);
        }
        jdbc.update("UPDATE identity.user_account SET status = 0 WHERE id = ?", OWNER);
        assertTrue(reader.read(ARTICLE, null, ContentRating.GENERAL, 1024).isEmpty());
    }

    @Test
    void enforcesRatingAndChecksTheByteBudgetBeforeReadingBodies() {
        jdbc.update("UPDATE content.article SET content_rating = 'ADULT' WHERE id = ?", ARTICLE);
        assertEquals(403, assertThrows(BusinessException.class, () -> reader.read(ARTICLE, null, ContentRating.GENERAL, 1024)).getStatus());
        assertTrue(reader.read(ARTICLE, OWNER, ContentRating.GENERAL, 1024).isPresent());
        assertTrue(reader.read(ARTICLE, OWNER + 1, ContentRating.ADULT, 1024).isPresent());
        assertEquals(413, assertThrows(BusinessException.class, () -> reader.read(ARTICLE, OWNER, ContentRating.GENERAL, 1)).getStatus());
    }
}
