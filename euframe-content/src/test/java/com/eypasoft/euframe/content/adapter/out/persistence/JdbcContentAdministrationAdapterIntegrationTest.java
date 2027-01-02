package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.content.api.model.ArticleRevisionStatus;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.query.ContentAdministrationView;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JdbcContentAdministrationAdapterIntegrationTest {
    private static final long AUTHOR_ID = 9_810_001L;
    private static final long REVIEWER_ID = 9_810_002L;
    private static final long INTRUDER_ID = 9_810_003L;
    private static final long ARTICLE_ID_BASE = 9_820_000L;
    private static final long CHAPTER_ID_BASE = 9_830_000L;
    private static final long ASSET_ID_BASE = 9_840_000L;

    private JdbcTemplate jdbc;
    private JdbcContentAdministrationAdapter adapter;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        adapter = new JdbcContentAdministrationAdapter(new NamedParameterJdbcTemplate(dataSource));
        cleanup();
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, username, nickname, password, status, role,
                    created_at, updated_at, version, token_version
                ) VALUES (?, 'admin-content-it-user', 'Admin Test Author', 'integration-test', 1, 'USER',
                          CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, AUTHOR_ID);
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void findPaginatesWithLateRowLookupFiltersByTitleKeywordAndEnrichesFields() {
        OffsetDateTime t1 = OffsetDateTime.parse("2026-08-01T10:00:00Z");
        OffsetDateTime t2 = OffsetDateTime.parse("2026-08-02T10:00:00Z");
        OffsetDateTime t3 = OffsetDateTime.parse("2026-08-03T10:00:00Z");

        long draftVideo = insertArticle(1, "VIDEO", "DRAFT", "Starlight Draft Alpha", t1, t1);
        long reviewLit = insertArticle(2, "LITERATURE", "IN_REVIEW", "starlight Novel Beta", t2, t2);
        long publishedLit = insertArticle(3, "LITERATURE", "PUBLISHED", "STARLIGHT Chronicle Gamma", t2, t2);
        long rejectedGame = insertArticle(4, "GAME", "REJECTED", "Unrelated Game", t3, t3);
        long deletedVideo = insertArticle(5, "VIDEO", "DRAFT", "Starlight Deleted", t3, t3);
        jdbc.update("UPDATE content.article SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?", deletedVideo);

        insertStats(publishedLit, 42, 7);
        insertLiterature(reviewLit, 1200, 2);
        insertLiterature(publishedLit, 3400, 3);
        insertRevision(publishedLit, "IN_REVIEW", "{\"title\":\"Revised Gamma\"}", t3);

        PageResult<ContentAdministrationView.Item> page1 =
                adapter.find(null, null, "starlight", new PageWindow(0, 2));
        PageResult<ContentAdministrationView.Item> page2 =
                adapter.find(null, null, "starlight", new PageWindow(1, 2));

        assertEquals(3L, page1.totalElements());
        assertEquals(List.of(publishedLit, reviewLit),
                page1.content().stream().map(ContentAdministrationView.Item::id).toList());
        assertEquals(List.of(draftVideo),
                page2.content().stream().map(ContentAdministrationView.Item::id).toList());

        ContentAdministrationView.Item gamma = page1.content().getFirst();
        assertEquals("admin-content-it-user", gamma.authorUsername());
        assertEquals("Admin Test Author", gamma.authorNickname());
        assertEquals(42L, gamma.viewCount());
        assertEquals(7L, gamma.likeCount());
        assertEquals(ArticleRevisionStatus.IN_REVIEW, gamma.revisionStatus());
        assertEquals(3, gamma.chapterCount());
        assertEquals(3400, gamma.wordCount());

        ContentAdministrationView.Item beta = page1.content().get(1);
        assertNull(beta.revisionStatus());
        assertEquals(2, beta.chapterCount());
        assertEquals(1200, beta.wordCount());

        ContentAdministrationView.Item alpha = page2.content().getFirst();
        assertNull(alpha.chapterCount());
        assertNull(alpha.wordCount());

        PageResult<ContentAdministrationView.Item> filtered =
                adapter.find(ArticleType.GAME, ArticleStatus.REJECTED, "unrelated", new PageWindow(0, 10));
        assertEquals(1L, filtered.totalElements());
        assertEquals(rejectedGame, filtered.content().getFirst().id());
    }

    @Test
    void findReviewQueuePaginatesOrderedKeysAndPreservesJsonbFallbacks() {
        OffsetDateTime t1 = OffsetDateTime.parse("2020-01-01T00:01:00Z");
        OffsetDateTime t2 = OffsetDateTime.parse("2020-01-01T00:02:00Z");
        OffsetDateTime t3 = OffsetDateTime.parse("2020-01-01T00:03:00Z");
        OffsetDateTime t4 = OffsetDateTime.parse("2020-01-01T00:04:00Z");

        long subVideo = insertArticle(11, "VIDEO", "IN_REVIEW", "Queued Video Submission", t1, t1);
        long revLitWithJson = insertArticle(12, "LITERATURE", "PUBLISHED", "Original Lit Title", t1, t1);
        long subLit = insertArticle(13, "LITERATURE", "IN_REVIEW", "Queued Lit Submission", t1, t3);
        long revLitFallback = insertArticle(14, "LITERATURE", "PUBLISHED", "Fallback Lit Title", t1, t1);
        long deletedSub = insertArticle(15, "VIDEO", "IN_REVIEW", "Deleted Sub", t1, t1);
        jdbc.update("UPDATE content.article SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?", deletedSub);

        insertLiterature(revLitWithJson, 1500, 1);
        insertLiterature(subLit, 2100, 2);
        insertLiterature(revLitFallback, 3200, 4);

        // Revision with JSONB title + chapters array (3 chapters in JSONB vs 1 in DB)
        insertRevision(revLitWithJson, "IN_REVIEW",
                "{\"title\":\"Revision JSON Title\",\"content\":{\"chapters\":[{},{},{}]}}", t2);
        // Revision missing title and with non-array chapters -> falls back to article.title & DB chapter count (4)
        insertRevision(revLitFallback, "IN_REVIEW",
                "{\"content\":{\"chapters\":{\"not\":\"array\"}}}", t4);

        PageResult<ContentAdministrationView.QueueItem> firstPage =
                adapter.findReviewQueue(null, null, new PageWindow(0, 2));
        PageResult<ContentAdministrationView.QueueItem> secondPage =
                adapter.findReviewQueue(null, null, new PageWindow(1, 2));

        assertEquals(List.of(subVideo, revLitWithJson),
                firstPage.content().stream().map(ContentAdministrationView.QueueItem::id).toList());
        assertEquals(List.of(subLit, revLitFallback),
                secondPage.content().stream().map(ContentAdministrationView.QueueItem::id).toList());

        ContentAdministrationView.QueueItem item1 = firstPage.content().getFirst();
        assertEquals(ContentAdministrationView.ReviewSubject.SUBMISSION, item1.subject());
        assertEquals("Queued Video Submission", item1.title());
        assertNull(item1.chapterCount());
        assertNull(item1.wordCount());

        ContentAdministrationView.QueueItem item2 = firstPage.content().get(1);
        assertEquals(ContentAdministrationView.ReviewSubject.REVISION, item2.subject());
        assertEquals("Revision JSON Title", item2.title());
        assertEquals(3, item2.chapterCount());
        assertEquals(1500, item2.wordCount());

        ContentAdministrationView.QueueItem item3 = secondPage.content().getFirst();
        assertEquals(ContentAdministrationView.ReviewSubject.SUBMISSION, item3.subject());
        assertEquals("Queued Lit Submission", item3.title());
        assertEquals(2, item3.chapterCount());
        assertEquals(2100, item3.wordCount());

        ContentAdministrationView.QueueItem item4 = secondPage.content().get(1);
        assertEquals(ContentAdministrationView.ReviewSubject.REVISION, item4.subject());
        assertEquals("Fallback Lit Title", item4.title());
        assertEquals(4, item4.chapterCount());
        assertEquals(3200, item4.wordCount());

        // Filter by type and subject
        PageResult<ContentAdministrationView.QueueItem> litRevisions = adapter.findReviewQueue(
                ArticleType.LITERATURE, ContentAdministrationView.ReviewSubject.REVISION, new PageWindow(0, 10));
        assertEquals(List.of(revLitWithJson, revLitFallback),
                litRevisions.content().stream()
                        .filter(i -> i.id() >= ARTICLE_ID_BASE && i.id() < ARTICLE_ID_BASE + 1_000)
                        .map(ContentAdministrationView.QueueItem::id)
                        .toList());

        PageResult<ContentAdministrationView.QueueItem> videoSubmissions = adapter.findReviewQueue(
                ArticleType.VIDEO, ContentAdministrationView.ReviewSubject.SUBMISSION, new PageWindow(0, 10));
        assertEquals(List.of(subVideo),
                videoSubmissions.content().stream()
                        .filter(i -> i.id() >= ARTICLE_ID_BASE && i.id() < ARTICLE_ID_BASE + 1_000)
                        .map(ContentAdministrationView.QueueItem::id)
                        .toList());
    }

    @Test
    void findReturnsZeroChapterCountForLiteratureWithoutChaptersAndShortCircuitsPartialFirstPage() {
        OffsetDateTime t1 = OffsetDateTime.parse("2026-08-04T10:00:00Z");
        long emptyLit = insertArticle(21, "LITERATURE", "DRAFT", "ZeroChapter Novel", t1, t1);
        insertLiterature(emptyLit, 0, 0);

        PageResult<ContentAdministrationView.Item> page =
                adapter.find(ArticleType.LITERATURE, ArticleStatus.DRAFT, "ZeroChapter", new PageWindow(0, 10));

        assertEquals(1L, page.totalElements());
        assertEquals(1, page.content().size());
        assertEquals(emptyLit, page.content().getFirst().id());
        assertEquals(0, page.content().getFirst().chapterCount());
        assertEquals(0, page.content().getFirst().wordCount());

        PageResult<ContentAdministrationView.Item> emptyPage =
                adapter.find(ArticleType.LITERATURE, ArticleStatus.DRAFT, "NoSuchTitleXYZ", new PageWindow(0, 10));
        assertEquals(0L, emptyPage.totalElements());
        assertTrue(emptyPage.content().isEmpty());
    }

    @Test
    void findReviewQueueTypeFilteredFullPageCombinesSubmissionAndRevisionCountsAndZeroChapterFallback() {
        OffsetDateTime t1 = OffsetDateTime.parse("2020-01-02T00:01:00Z");
        OffsetDateTime t2 = OffsetDateTime.parse("2020-01-02T00:02:00Z");
        OffsetDateTime t3 = OffsetDateTime.parse("2020-01-02T00:03:00Z");

        long subLitZeroChapters = insertArticle(31, "LITERATURE", "IN_REVIEW", "Zero Chapter Lit Sub", t1, t1);
        long revLit = insertArticle(32, "LITERATURE", "PUBLISHED", "Lit With Revision", t1, t1);
        long subLitTwoChapters = insertArticle(33, "LITERATURE", "IN_REVIEW", "Two Chapter Lit Sub", t1, t3);
        long otherTypeSub = insertArticle(34, "VIDEO", "IN_REVIEW", "Other Video Sub", t1, t1);

        insertLiterature(subLitZeroChapters, 0, 0);
        insertLiterature(revLit, 900, 3);
        insertLiterature(subLitTwoChapters, 1800, 2);
        insertRevision(revLit, "IN_REVIEW", "{\"title\":\"Rev Lit Title\"}", t2);

        long expectedLitQueueCount = jdbc.queryForObject("""
                SELECT (SELECT COUNT(*) FROM content.article a
                        WHERE a.status = 'IN_REVIEW' AND a.deleted_at IS NULL AND a.article_type = 'LITERATURE')
                     + (SELECT COUNT(*) FROM content.article_revision r
                        JOIN content.article a ON a.id = r.article_id
                        WHERE r.status = 'IN_REVIEW' AND a.deleted_at IS NULL AND a.article_type = 'LITERATURE')
                """, Long.class);

        PageResult<ContentAdministrationView.QueueItem> fullFirstPage =
                adapter.findReviewQueue(ArticleType.LITERATURE, null, new PageWindow(0, 2));

        assertEquals(expectedLitQueueCount, fullFirstPage.totalElements());
        assertEquals(2, fullFirstPage.content().size());
        assertEquals(subLitZeroChapters, fullFirstPage.content().getFirst().id());
        assertEquals(0, fullFirstPage.content().getFirst().chapterCount());
        assertEquals(revLit, fullFirstPage.content().get(1).id());
        assertEquals(3, fullFirstPage.content().get(1).chapterCount());

        PageResult<ContentAdministrationView.QueueItem> partialVideoPage =
                adapter.findReviewQueue(ArticleType.VIDEO, ContentAdministrationView.ReviewSubject.SUBMISSION,
                        new PageWindow(0, 50));
        assertTrue(partialVideoPage.content().stream().anyMatch(i -> i.id() == otherTypeSub));
        assertEquals(partialVideoPage.content().size(), partialVideoPage.totalElements());
    }

    @Test
    void findReviewRecordCountsAuthorSubmissionsAndRejectionsExcludingDeleted() {
        OffsetDateTime t1 = OffsetDateTime.parse("2026-08-05T10:00:00Z");
        long inReview = insertArticle(41, "VIDEO", "IN_REVIEW", "Target Review Article", t1, t1);
        insertArticle(42, "VIDEO", "PUBLISHED", "Published Article", t1, t1);
        insertArticle(43, "GAME", "REJECTED", "Rejected Article One", t1, t1);
        insertArticle(44, "MUSIC", "REJECTED", "Rejected Article Two", t1, t1);
        long deletedRejected = insertArticle(45, "VIDEO", "REJECTED", "Deleted Rejected Article", t1, t1);
        jdbc.update("UPDATE content.article SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?", deletedRejected);

        var record = adapter.findReviewRecord(inReview).orElseThrow();
        assertEquals(inReview, record.id());
        assertEquals(AUTHOR_ID, record.author().id());
        assertEquals("admin-content-it-user", record.author().username());
        assertEquals(4L, record.author().submissionCount());
        assertEquals(2L, record.author().rejectedCount());

        assertTrue(adapter.findReviewRecord(deletedRejected).isEmpty());
    }

    @Test
    void v194AdminTitleAndInReviewPartialIndexesExist() {
        List<String> indexes = jdbc.queryForList("""
                SELECT indexname
                FROM pg_indexes
                WHERE schemaname = 'content' AND tablename = 'article'
                """, String.class);
        assertTrue(Set.copyOf(indexes).containsAll(List.of(
                "idx_article_active_title_trgm",
                "idx_article_in_review_updated",
                "idx_article_type_in_review_updated"
        )));
    }

    @Test
    void findUsableReviewImageIdsFiltersByOwnershipReadyStatusImageKindAndActiveArticle() {
        jdbc.batchUpdate("""
                INSERT INTO identity.user_account (
                    id, username, nickname, password, status, role,
                    created_at, updated_at, version, token_version
                ) VALUES (?, ?, ?, 'integration-test', 1, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, List.of(
                new Object[]{REVIEWER_ID, "admin-content-it-reviewer", "Reviewer", "EDITOR"},
                new Object[]{INTRUDER_ID, "admin-content-it-intruder", "Intruder", "USER"}
        ));

        OffsetDateTime now = OffsetDateTime.parse("2026-08-06T10:00:00Z");
        long activeArticle = insertArticle(51, "LITERATURE", "IN_REVIEW", "Bulk Image Validation Novel", now, now);
        long deletedArticle = insertArticle(52, "LITERATURE", "IN_REVIEW", "Deleted Novel", now, now);
        jdbc.update("UPDATE content.article SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?", deletedArticle);

        long authorReadyImage = insertMediaAsset(1, AUTHOR_ID, "IMAGE", "image/png", "READY");
        long reviewerReadyImage = insertMediaAsset(2, REVIEWER_ID, "IMAGE", "image/jpeg", "READY");
        long intruderReadyImage = insertMediaAsset(3, INTRUDER_ID, "IMAGE", "image/png", "READY");
        long authorPendingImage = insertMediaAsset(4, AUTHOR_ID, "IMAGE", "image/png", "UPLOADING");
        long authorReadyVideo = insertMediaAsset(5, AUTHOR_ID, "VIDEO", "video/mp4", "READY");
        long missingAsset = ASSET_ID_BASE + 999;

        List<Long> candidates = List.of(
                authorReadyImage, reviewerReadyImage, intruderReadyImage,
                authorPendingImage, authorReadyVideo, missingAsset, authorReadyImage
        );

        assertEquals(
                Set.of(authorReadyImage, reviewerReadyImage),
                adapter.findUsableReviewImageIds(activeArticle, candidates, REVIEWER_ID)
        );
        assertTrue(adapter.findUsableReviewImageIds(deletedArticle, candidates, REVIEWER_ID).isEmpty());
        assertTrue(adapter.findUsableReviewImageIds(activeArticle, List.of(), REVIEWER_ID).isEmpty());
    }

    private long insertArticle(
            int sequence,
            String type,
            String status,
            String title,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt
    ) {
        long id = ARTICLE_ID_BASE + sequence;
        jdbc.update("""
                INSERT INTO content.article (
                    id, author_id, article_type, status, visibility, title, summary,
                    body_html, published_at, created_at, updated_at
                ) VALUES (?, ?, ?, ?, 'PUBLIC', ?, 'summary', '',
                          CASE WHEN ? = 'PUBLISHED' THEN ? ELSE NULL END, ?, ?)
                """, id, AUTHOR_ID, type, status, title, status, createdAt, createdAt, updatedAt);
        return id;
    }

    private void insertStats(long articleId, long views, long likes) {
        jdbc.update("""
                INSERT INTO content.article_stat (
                    article_id, view_count, like_count, comment_count, favorite_count
                ) VALUES (?, ?, ?, 0, 0)
                """, articleId, views, likes);
    }

    private void insertLiterature(long articleId, int wordCount, int chapters) {
        jdbc.update("""
                INSERT INTO content.literature_article (article_id, word_count, reading_minutes)
                VALUES (?, ?, 1)
                """, articleId, wordCount);
        for (int i = 0; i < chapters; i++) {
            long chapterId = CHAPTER_ID_BASE + (articleId - ARTICLE_ID_BASE) * 100 + i;
            jdbc.update("""
                    INSERT INTO content.literature_chapter (id, article_id, "position", title, body_html, word_count)
                    VALUES (?, ?, ?, ?, '<p>body</p>', 100)
                    """, chapterId, articleId, i, "Chapter " + (i + 1));
        }
    }

    private void insertRevision(long articleId, String status, String contentJson, OffsetDateTime submittedAt) {
        jdbc.update("""
                INSERT INTO content.article_revision (article_id, status, content, submitted_at)
                VALUES (?, ?, CAST(? AS jsonb), ?)
                """, articleId, status, contentJson, submittedAt);
    }

    private long insertMediaAsset(int sequence, long ownerId, String mediaKind, String mimeType, String status) {
        long id = ASSET_ID_BASE + sequence;
        String sha = String.format("%064x", id);
        jdbc.update("""
                INSERT INTO content.media_asset (
                    id, owner_id, storage_location_code, bucket_name, storage_key,
                    original_filename, media_kind, mime_type, byte_size, sha256, status
                ) VALUES (?, ?, 's3', 'content', ?, ?, ?, ?, 128, ?, ?)
                """, id, ownerId, "admin-it/" + id, "asset-" + id, mediaKind, mimeType, sha, status);
        return id;
    }

    private void cleanup() {
        if (jdbc == null) {
            return;
        }
        jdbc.update("DELETE FROM content.article WHERE id >= ? AND id < ?",
                ARTICLE_ID_BASE, ARTICLE_ID_BASE + 1_000);
        jdbc.update("DELETE FROM content.media_asset WHERE id >= ? AND id < ?",
                ASSET_ID_BASE, ASSET_ID_BASE + 1_000);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?, ?)",
                AUTHOR_ID, REVIEWER_ID, INTRUDER_ID);
    }
}
