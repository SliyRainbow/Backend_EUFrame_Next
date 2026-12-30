package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.application.command.CreatorWorkBatchService;
import com.eypasoft.euframe.content.application.command.DeleteContentArticleService;
import com.eypasoft.euframe.content.application.command.TransitionContentArticleStatusService;
import com.eypasoft.euframe.content.application.port.in.BatchManageCreatorWorksUseCase.WorkTarget;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class CreatorWorkBatchIntegrationTest {
    private static final long OWNER = 9_730_001L;
    private static final long OTHER = 9_730_002L;
    private static final long ARTICLE_BASE = 9_731_000L;

    private JdbcTemplate jdbc;
    private CreatorWorkBatchService batchService;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        var namedJdbc = new NamedParameterJdbcTemplate(dataSource);
        var updateAdapter = new JdbcUpdateContentArticleAdapter(namedJdbc);
        var revisionAdapter = new JdbcArticleRevisionAdapter(namedJdbc, new ObjectMapper().findAndRegisterModules());
        batchService = new CreatorWorkBatchService(
                new DeleteContentArticleService(updateAdapter, revisionAdapter),
                new TransitionContentArticleStatusService(updateAdapter));
        cleanup();
        insertUser(OWNER);
        insertUser(OTHER);
    }

    @AfterEach
    void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.article WHERE id >= ? AND id < ?", ARTICLE_BASE, ARTICLE_BASE + 100);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?)", OWNER, OTHER);
    }

    @Test
    void batchDeleteSoftDeletesOwnedMatchingVersionsCleansRevisionsAndIsolatesFailures() {
        long ownOk = insertArticle(1, OWNER, "PUBLISHED", 2);
        long ownStale = insertArticle(2, OWNER, "DRAFT", 3);
        long otherOwned = insertArticle(3, OTHER, "DRAFT", 0);
        jdbc.update("""
                INSERT INTO content.article_revision(article_id, status, content)
                VALUES (?, 'DRAFT', '{}'::jsonb)
                """, ownOk);

        var result = batchService.batchDelete(OWNER, List.of(
                new WorkTarget(ownOk, 2),
                new WorkTarget(ownStale, 1),
                new WorkTarget(otherOwned, 0)
        ));

        assertEquals(List.of(Long.toString(ownOk)), result.succeeded());
        assertEquals(2, result.failed().size());
        assertEquals(409, result.failed().get(0).status());
        assertEquals(403, result.failed().get(1).status());
        assertNotNull(jdbc.queryForObject("SELECT deleted_at FROM content.article WHERE id = ?", Object.class, ownOk));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM content.article_revision WHERE article_id = ?", Integer.class, ownOk));
        assertNull(jdbc.queryForObject("SELECT deleted_at FROM content.article WHERE id = ?", Object.class, ownStale));
        assertNull(jdbc.queryForObject("SELECT deleted_at FROM content.article WHERE id = ?", Object.class, otherOwned));
    }

    @Test
    void batchUpdateStatusArchivesAndRestoresWithOptimisticLocking() {
        long published = insertArticle(10, OWNER, "PUBLISHED", 4);
        long inReview = insertArticle(11, OWNER, "IN_REVIEW", 1);
        long stale = insertArticle(12, OWNER, "PUBLISHED", 5);

        var archiveResult = batchService.batchUpdateStatus(OWNER, ArticleStatus.ARCHIVED, List.of(
                new WorkTarget(published, 4),
                new WorkTarget(inReview, 1),
                new WorkTarget(stale, 2)
        ));

        assertEquals(List.of(Long.toString(published)), archiveResult.succeeded());
        assertEquals(2, archiveResult.failed().size());
        assertEquals("ARCHIVED", jdbc.queryForObject("SELECT status FROM content.article WHERE id = ?", String.class, published));
        assertEquals(5L, jdbc.queryForObject("SELECT version FROM content.article WHERE id = ?", Long.class, published));
        assertEquals("IN_REVIEW", jdbc.queryForObject("SELECT status FROM content.article WHERE id = ?", String.class, inReview));
        assertEquals("PUBLISHED", jdbc.queryForObject("SELECT status FROM content.article WHERE id = ?", String.class, stale));

        var restoreResult = batchService.batchUpdateStatus(OWNER, ArticleStatus.DRAFT, List.of(
                new WorkTarget(published, 5),
                new WorkTarget(inReview, 1)
        ));
        assertEquals(List.of(Long.toString(published), Long.toString(inReview)), restoreResult.succeeded());
        assertEquals(List.of(), restoreResult.failed());
        assertEquals("DRAFT", jdbc.queryForObject("SELECT status FROM content.article WHERE id = ?", String.class, published));
        assertEquals("DRAFT", jdbc.queryForObject("SELECT status FROM content.article WHERE id = ?", String.class, inReview));
    }

    private void insertUser(long id) {
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, username, nickname, password, status, role,
                    created_at, updated_at, version, token_version
                ) VALUES (?, ?, 'Batch Test', 'integration-test', 1, 'USER',
                          CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, id, "creator-batch-it-" + id);
    }

    private long insertArticle(int seq, long authorId, String status, long version) {
        long id = ARTICLE_BASE + seq;
        jdbc.update("""
                INSERT INTO content.article (
                    id, author_id, article_type, status, visibility, title, summary,
                    body_html, published_at, version, created_at, updated_at
                ) VALUES (?, ?, 'VIDEO', ?, 'PUBLIC', ?, 'summary', '',
                          CASE WHEN ? = 'PUBLISHED' THEN CURRENT_TIMESTAMP ELSE NULL END,
                          ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, id, authorId, status, "Batch Work " + seq, status, version);
        return id;
    }
}
