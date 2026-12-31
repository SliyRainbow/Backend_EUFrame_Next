package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.application.command.CreatorWorkBatchService;
import com.eypasoft.euframe.content.application.port.in.BatchManageCreatorWorksUseCase.WorkTarget;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CreatorWorkBatchIntegrationTest {
    private static final long OWNER = 9_730_001L;
    private static final long OTHER = 9_730_002L;
    private static final long ARTICLE_BASE = 9_731_000L;

    private JdbcTemplate jdbc;
    private CreatorWorkBatchService batchService;
    private AtomicInteger sqlCount;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        sqlCount = new AtomicInteger();
        var namedJdbc = new NamedParameterJdbcTemplate(countingDataSource(dataSource, sqlCount));
        var updateAdapter = new JdbcUpdateContentArticleAdapter(namedJdbc);
        var revisionAdapter = new JdbcArticleRevisionAdapter(namedJdbc, new ObjectMapper().findAndRegisterModules());
        batchService = new CreatorWorkBatchService(updateAdapter, revisionAdapter);
        cleanup();
        insertUser(OWNER);
        insertUser(OTHER);
    }

    @AfterEach
    void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.article WHERE id >= ? AND id < ?", ARTICLE_BASE, ARTICLE_BASE + 200);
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

    @Test
    void fiftyItemBatchStatusAndDeleteAdvanceCacheRevisionsOnceAndStayWithinSqlBudget() {
        List<WorkTarget> statusTargets = new ArrayList<>(50);
        for (int i = 0; i < 50; i++) {
            long id = insertArticle(20 + i, OWNER, "PUBLISHED", 0);
            statusTargets.add(new WorkTarget(id, 0L));
        }
        long articleRevBeforeStatus = cacheRevision("content-article");
        long feedRevBeforeStatus = cacheRevision("content-feed");
        sqlCount.set(0);
        long statusStart = System.nanoTime();
        var statusResult = batchService.batchUpdateStatus(OWNER, ArticleStatus.ARCHIVED, statusTargets);
        long statusMs = (System.nanoTime() - statusStart) / 1_000_000L;
        int statusSql = sqlCount.get();

        assertEquals(50, statusResult.succeeded().size());
        assertEquals(List.of(), statusResult.failed());
        assertTrue(statusSql <= 2, "Expected <= 2 SQL statements for creator batch status, got " + statusSql);
        assertEquals(1L, cacheRevision("content-article") - articleRevBeforeStatus);
        assertEquals(1L, cacheRevision("content-feed") - feedRevBeforeStatus);

        List<WorkTarget> deleteTargets = new ArrayList<>(50);
        for (int i = 0; i < 50; i++) {
            long id = insertArticle(100 + i, OWNER, "DRAFT", 0);
            jdbc.update("""
                    INSERT INTO content.article_revision(article_id, status, content)
                    VALUES (?, 'DRAFT', '{}'::jsonb)
                    """, id);
            deleteTargets.add(new WorkTarget(id, 0L));
        }
        long articleRevBeforeDelete = cacheRevision("content-article");
        long feedRevBeforeDelete = cacheRevision("content-feed");
        sqlCount.set(0);
        long deleteStart = System.nanoTime();
        var deleteResult = batchService.batchDelete(OWNER, deleteTargets);
        long deleteMs = (System.nanoTime() - deleteStart) / 1_000_000L;
        int deleteSql = sqlCount.get();

        assertEquals(50, deleteResult.succeeded().size());
        assertEquals(List.of(), deleteResult.failed());
        assertTrue(deleteSql <= 3, "Expected <= 3 SQL statements for creator batch delete, got " + deleteSql);
        assertEquals(1L, cacheRevision("content-article") - articleRevBeforeDelete);
        assertEquals(1L, cacheRevision("content-feed") - feedRevBeforeDelete);
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM content.article_revision WHERE article_id >= ? AND article_id < ?",
                Integer.class, ARTICLE_BASE + 100, ARTICLE_BASE + 150));
    }

    private long cacheRevision(String cacheName) {
        return jdbc.queryForObject("SELECT revision FROM system.cache_revision WHERE cache_name = ?", Long.class, cacheName);
    }

    private static DataSource countingDataSource(DataSource delegate, AtomicInteger counter) {
        return (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    Object result = method.invoke(delegate, args);
                    if (result instanceof Connection conn) {
                        return wrapConnection(conn, counter);
                    }
                    return result;
                }
        );
    }

    private static Connection wrapConnection(Connection delegate, AtomicInteger counter) {
        return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    Object result = method.invoke(delegate, args);
                    if (result instanceof PreparedStatement ps) {
                        return wrapStatement(ps, PreparedStatement.class, counter);
                    }
                    if (result instanceof Statement st) {
                        return wrapStatement(st, Statement.class, counter);
                    }
                    return result;
                }
        );
    }

    private static Object wrapStatement(Statement delegate, Class<?> iface, AtomicInteger counter) {
        return Proxy.newProxyInstance(
                iface.getClassLoader(),
                new Class<?>[]{iface},
                (proxy, method, args) -> {
                    if (method.getName().startsWith("execute")) {
                        counter.incrementAndGet();
                    }
                    return method.invoke(delegate, args);
                }
        );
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
