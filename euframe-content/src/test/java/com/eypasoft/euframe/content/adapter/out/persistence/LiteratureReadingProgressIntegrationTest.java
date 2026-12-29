package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.ContentPolicyTestFixture;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ArticleVisibility;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel;
import com.eypasoft.euframe.content.application.command.LiteratureReadingProgressService;
import com.eypasoft.euframe.content.application.query.LiteratureReadingProgressView;
import com.eypasoft.euframe.content.domain.model.LiteratureWordCount;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 文学阅读进度 PostgreSQL 集成测试：验证 V175 建表约束、last-write-wins 时间戳冲突解决、
 * 章节删除后的级联清理与读侧优雅回退。
 */
class LiteratureReadingProgressIntegrationTest {

    private static final long AUTHOR_ID = 9_881_001L;
    private static final long READER_ID = 9_881_002L;
    private static final String REQUEST_HASH = "f".repeat(64);

    private JdbcTemplate jdbc;
    private JdbcCreateContentArticleAdapter creates;
    private JdbcUpdateContentArticleAdapter updates;
    private JdbcLiteratureReadingProgressStore store;
    private LiteratureReadingProgressService service;
    private final List<UUID> requestIds = new ArrayList<>();
    private final List<Long> articleIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        DataSource dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        NamedParameterJdbcTemplate namedJdbc = new NamedParameterJdbcTemplate(dataSource);
        creates = new JdbcCreateContentArticleAdapter(namedJdbc);
        updates = new JdbcUpdateContentArticleAdapter(namedJdbc);
        store = new JdbcLiteratureReadingProgressStore(namedJdbc);
        JdbcLiteratureChapterReader chapters = new JdbcLiteratureChapterReader(namedJdbc);
        service = new LiteratureReadingProgressService(store, chapters, ContentPolicyTestFixture.allowingReads());
        cleanup();
        seed();
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void upsertsProgressAndResolvesTimestampConflictsWithLastWriteWins() {
        long work = createPublishedWork("第一章", "第二章");
        List<Long> chapterIds = chapterIds(work);
        Instant t1 = Instant.parse("2026-09-27T10:00:00Z");
        Instant t2 = Instant.parse("2026-09-27T10:05:00Z");
        Instant t0 = Instant.parse("2026-09-27T09:55:00Z");

        LiteratureReadingProgressView first = service.upsert(work, READER_ID, ContentRating.GENERAL, chapterIds.get(0), 0.35, t1);
        assertEquals(Long.toString(chapterIds.get(0)), first.chapterId());
        assertEquals(0.35, first.scrollRatio());
        assertEquals(t1, first.updatedAt());

        // Older write must NOT overwrite newer server state
        LiteratureReadingProgressView stale = service.upsert(work, READER_ID, ContentRating.GENERAL, chapterIds.get(1), 0.90, t0);
        assertEquals(Long.toString(chapterIds.get(0)), stale.chapterId());
        assertEquals(0.35, stale.scrollRatio());
        assertEquals(t1, stale.updatedAt());

        // Newer write overwrites existing progress and clamps scroll ratio
        LiteratureReadingProgressView newer = service.upsert(work, READER_ID, ContentRating.GENERAL, chapterIds.get(1), 1.4, t2);
        assertEquals(Long.toString(chapterIds.get(1)), newer.chapterId());
        assertEquals(1.0, newer.scrollRatio());
        assertEquals(t2, newer.updatedAt());

        // Equal timestamp also wins (last-write-wins)
        LiteratureReadingProgressView equalTs = service.upsert(work, READER_ID, ContentRating.GENERAL, chapterIds.get(1), 0.72, t2);
        assertEquals(0.72, equalTs.scrollRatio());

        LiteratureReadingProgressView loaded = service.find(work, READER_ID, ContentRating.GENERAL).orElseThrow();
        assertEquals(equalTs, loaded);
    }

    @Test
    void deletingSavedChapterCleansUpStaleProgressAndFallsBackCleanly() {
        long work = createPublishedWork("第一章", "第二章");
        List<Long> ids = chapterIds(work);
        Instant now = Instant.parse("2026-09-27T10:00:00Z");

        service.upsert(work, READER_ID, ContentRating.GENERAL, ids.get(1), 0.6, now);
        assertTrue(service.find(work, READER_ID, ContentRating.GENERAL).isPresent());

        // Author removes chapter 2 from the published work
        long version = jdbc.queryForObject("SELECT version FROM content.article WHERE id = ?", Long.class, work);
        updates.update(work, AUTHOR_ID, version, new ContentArticleWriteModel(
                ArticleType.LITERATURE, ArticleStatus.PUBLISHED, ArticleVisibility.PUBLIC, "进度测试小说", null,
                "<p>简介</p>", List.of(), null, ContentRating.GENERAL, Instant.now(), List.of(), List.of(),
                new ContentArticleWriteModel.LiteratureWriteModel(List.of(
                        new ContentArticleWriteModel.LiteratureChapterWriteModel(ids.get(0), "第一章", 0, null)
                ))
        ));

        assertTrue(store.find(READER_ID, work).isEmpty());
        assertTrue(service.find(work, READER_ID, ContentRating.GENERAL).isEmpty());
    }

    @Test
    void databaseCheckConstraintRejectsOutOfRangeScrollRatio() {
        long work = createPublishedWork("第一章");
        long chapterId = chapterIds(work).getFirst();

        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("""
                INSERT INTO content.literature_reading_progress (user_id, article_id, chapter_id, scroll_ratio)
                VALUES (?, ?, ?, ?)
                """, READER_ID, work, chapterId, 1.5));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("""
                INSERT INTO content.literature_reading_progress (user_id, article_id, chapter_id, scroll_ratio)
                VALUES (?, ?, ?, ?)
                """, READER_ID, work, chapterId, -0.1));
    }

    private long createPublishedWork(String... chapterTitles) {
        UUID requestId = UUID.randomUUID();
        requestIds.add(requestId);
        List<ContentArticleWriteModel.LiteratureChapterWriteModel> chapters = new ArrayList<>();
        for (int i = 0; i < chapterTitles.length; i++) {
            String title = chapterTitles[i];
            chapters.add(new ContentArticleWriteModel.LiteratureChapterWriteModel(
                    null, title, i,
                    new ContentArticleWriteModel.ChapterText("<p>" + title + "</p>", title, LiteratureWordCount.of(title), List.of())
            ));
        }
        ContentArticleWriteModel model = new ContentArticleWriteModel(
                ArticleType.LITERATURE, ArticleStatus.PUBLISHED, ArticleVisibility.PUBLIC, "进度测试小说", null,
                "<p>简介</p>", List.of(), null, ContentRating.GENERAL, Instant.now(), List.of(), List.of(),
                new ContentArticleWriteModel.LiteratureWriteModel(chapters)
        );
        long id = creates.create(requestId, AUTHOR_ID, REQUEST_HASH, model).articleId();
        articleIds.add(id);
        return id;
    }

    private List<Long> chapterIds(long work) {
        return jdbc.queryForList(
                "SELECT id FROM content.literature_chapter WHERE article_id = ? ORDER BY position",
                Long.class, work);
    }

    private void seed() {
        for (long user : new long[]{AUTHOR_ID, READER_ID}) {
            jdbc.update("""
                    INSERT INTO identity.user_account (id, username, password, role, status, created_at, updated_at, version, token_version)
                    VALUES (?, ?, 'integration-test', 'USER', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                    """, user, "reading-progress-user-" + user);
        }
    }

    private void cleanup() {
        jdbc.update("DELETE FROM content.literature_reading_progress WHERE user_id IN (?, ?)", AUTHOR_ID, READER_ID);
        requestIds.forEach(id -> jdbc.update("DELETE FROM content.article_command WHERE request_id = ?", id));
        articleIds.forEach(id -> jdbc.update("DELETE FROM content.article WHERE id = ?", id));
        requestIds.clear();
        articleIds.clear();
        jdbc.update("DELETE FROM content.article_command WHERE actor_id = ?", AUTHOR_ID);
        jdbc.update("DELETE FROM content.article WHERE author_id = ?", AUTHOR_ID);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?)", AUTHOR_ID, READER_ID);
    }
}
