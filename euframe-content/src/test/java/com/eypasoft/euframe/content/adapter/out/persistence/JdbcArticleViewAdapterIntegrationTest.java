package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import javax.sql.DataSource;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JdbcArticleViewAdapterIntegrationTest {

    private static final long ARTICLE_ID = 9_200_001L;
    private static final long ARTICLE_WITHOUT_STAT_ID = 9_200_002L;
    private static final long TEST_USER_ID = 9_200_099L;

    private JdbcTemplate jdbc;
    private JdbcArticleViewAdapter views;

    @BeforeEach
    void setUp() {
        DataSource dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        views = new JdbcArticleViewAdapter(new NamedParameterJdbcTemplate(dataSource));
        cleanup();
        seed();
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void countsOneViewPerViewerPerDay() {
        LocalDate today = LocalDate.now();

        assertTrue(views.recordViewIfNew(ARTICLE_ID, "u1", today));
        assertFalse(views.recordViewIfNew(ARTICLE_ID, "u1", today));
        assertFalse(views.recordViewIfNew(ARTICLE_ID, "u1", today));
        assertTrue(views.recordViewIfNew(ARTICLE_ID, "ip:abcdef", today));

        assertEquals(2L, viewCount(ARTICLE_ID));
    }

    @Test
    void countsAgainOnANewDay() {
        LocalDate today = LocalDate.now();

        assertTrue(views.recordViewIfNew(ARTICLE_ID, "u1", today));
        assertTrue(views.recordViewIfNew(ARTICLE_ID, "u1", today.plusDays(1)));

        assertEquals(2L, viewCount(ARTICLE_ID));
    }

    @Test
    void ignoresViewsOfMissingArticleWithoutRaising() {
        // 详情读到文章到计数之间的删除竞态：静默不计，而不是外键违例炸掉请求
        assertFalse(views.recordViewIfNew(9_299_999L, "u1", LocalDate.now()));
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM content.article_view_dedup WHERE article_id = 9299999", Integer.class));
    }

    @Test
    void createsMissingStatRowDefensively() {
        // 正常路径 article_stat 随行创建；这里守住「行缺失也不丢计数」的兜底分支
        assertTrue(views.recordViewIfNew(ARTICLE_WITHOUT_STAT_ID, "u1", LocalDate.now()));
        assertEquals(1L, viewCount(ARTICLE_WITHOUT_STAT_ID));
    }

    @Test
    void concurrentViewsOfSameViewerCountExactlyOnce() throws Exception {
        LocalDate today = LocalDate.now();
        int contenders = 16;
        CountDownLatch ready = new CountDownLatch(contenders);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger counted = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(contenders);
        List<Runnable> tasks = IntStream.range(0, contenders)
                .mapToObj(i -> (Runnable) () -> {
                    ready.countDown();
                    try {
                        go.await(5, TimeUnit.SECONDS);
                        if (views.recordViewIfNew(ARTICLE_ID, "u-race", today)) counted.incrementAndGet();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                })
                .toList();
        tasks.forEach(pool::submit);
        assertTrue(ready.await(10, TimeUnit.SECONDS));
        go.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));

        assertEquals(1, counted.get());
        assertEquals(1L, viewCount(ARTICLE_ID));
        assertEquals(1L, jdbc.queryForObject(
                "SELECT view_count FROM content.article_view_daily WHERE article_id=? AND viewed_on=?", Long.class, ARTICLE_ID, today));
    }

    @Test
    void purgeRemovesOnlyMarksOlderThanCutoff() {
        LocalDate today = LocalDate.now();
        views.recordViewIfNew(ARTICLE_ID, "u-old", today.minusDays(2));
        views.recordViewIfNew(ARTICLE_ID, "u-edge", today.minusDays(1));
        views.recordViewIfNew(ARTICLE_ID, "u-new", today);

        int purged = views.purgeViewMarksBefore(today.minusDays(1));

        assertEquals(1, purged);
        assertEquals(2, jdbc.queryForObject(
                "SELECT COUNT(*) FROM content.article_view_dedup WHERE article_id = ?", Integer.class, ARTICLE_ID));
    }

    @Test
    void dailyRetentionIsIndependentOfShortLivedViewerDeduplication() {
        LocalDate today = LocalDate.of(2026, 11, 19);
        views.recordViewIfNew(ARTICLE_ID, "visitor", today.minusDays(91));
        views.recordViewIfNew(ARTICLE_ID, "visitor", today.minusDays(1));
        assertEquals(1, views.purgeDailyViewsBefore(today.minusDays(90)));
        assertEquals(1L, jdbc.queryForObject("SELECT count(*) FROM content.article_view_daily WHERE article_id=?", Long.class, ARTICLE_ID));
        assertEquals(2L, viewCount(ARTICLE_ID));
    }

    private long viewCount(long articleId) {
        Long count = jdbc.queryForObject(
                "SELECT view_count FROM content.article_stat WHERE article_id = ?", Long.class, articleId);
        return count == null ? 0 : count;
    }

    private void seed() {
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, username, password, role, status,
                    created_at, updated_at, version, token_version
                ) VALUES (?, ?, 'integration-test', 'USER', 1,
                          CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, TEST_USER_ID, "article-view-it-" + TEST_USER_ID);
        jdbc.update("""
                INSERT INTO content.article
                    (id, author_id, article_type, status, visibility, slug, title, body_html, published_at)
                VALUES (?, ?, 'VIDEO', 'PUBLISHED', 'PUBLIC', 'article-view-it', 'View IT', '<p>Body</p>', CURRENT_TIMESTAMP)
                """, ARTICLE_ID, TEST_USER_ID);
        jdbc.update("INSERT INTO content.article_stat (article_id) VALUES (?)", ARTICLE_ID);
        jdbc.update("""
                INSERT INTO content.article
                    (id, author_id, article_type, status, visibility, slug, title, body_html, published_at)
                VALUES (?, ?, 'VIDEO', 'PUBLISHED', 'PUBLIC', 'article-view-it-no-stat', 'View IT no stat', '<p>Body</p>', CURRENT_TIMESTAMP)
                """, ARTICLE_WITHOUT_STAT_ID, TEST_USER_ID);
    }

    private void cleanup() {
        jdbc.update("DELETE FROM content.article WHERE id IN (?, ?)", ARTICLE_ID, ARTICLE_WITHOUT_STAT_ID);
        jdbc.update("DELETE FROM identity.user_account WHERE id = ?", TEST_USER_ID);
    }
}
