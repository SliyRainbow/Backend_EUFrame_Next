package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.application.port.in.GetCreatorDashboardUseCase.WorkSort;
import com.eypasoft.euframe.content.application.query.CreatorDashboardQueryService;
import com.eypasoft.euframe.content.application.query.CreatorDashboardView;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JdbcCreatorDashboardReaderIntegrationTest {
    private static final long OWNER_ID = 9_700_001L;
    private static final long OTHER_OWNER_ID = 9_700_002L;
    private static final long ARTICLE_ID_BASE = 9_710_000L;
    private static final long ASSET_ID_BASE = 9_720_000L;

    private JdbcTemplate jdbc;
    private CreatorDashboardQueryService service;
    private final List<Long> articleIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        service = new CreatorDashboardQueryService(
                new JdbcCreatorDashboardReader(new NamedParameterJdbcTemplate(dataSource)));
        cleanup();
        insertUser(OWNER_ID);
        insertUser(OTHER_OWNER_ID);
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void dashboardIsOwnerScopedCountsAllStatusesAndCoalescesMissingStats() {
        insertArticle(1, OWNER_ID, "VIDEO", "DRAFT", "Draft", 1, null);
        insertArticle(2, OWNER_ID, "MUSIC", "IN_REVIEW", "Review", 2, stats(3, 2, 1, 1));
        insertArticle(3, OWNER_ID, "GALLERY", "REJECTED", "Rejected", 3, stats(4, 3, 2, 1));
        insertArticle(4, OWNER_ID, "LITERATURE", "PUBLISHED", "Published", 4, stats(10, 5, 4, 3));
        insertArticle(5, OWNER_ID, "GAME", "ARCHIVED", "Archived", 5, stats(2, 1, 1, 1));
        insertArticle(6, OTHER_OWNER_ID, "VIDEO", "PUBLISHED", "Other owner", 6, stats(999, 999, 999, 999));
        insertDeletedArticle(7, OWNER_ID);

        CreatorDashboardView.Dashboard dashboard = service.dashboard(OWNER_ID);

        assertEquals(1, dashboard.statusCounts().get("DRAFT"));
        assertEquals(1, dashboard.statusCounts().get("IN_REVIEW"));
        assertEquals(1, dashboard.statusCounts().get("REJECTED"));
        assertEquals(1, dashboard.statusCounts().get("PUBLISHED"));
        assertEquals(1, dashboard.statusCounts().get("ARCHIVED"));
        assertEquals(1, dashboard.publishedByType().get("LITERATURE"));
        assertEquals(0, dashboard.publishedByType().get("VIDEO"));
        assertEquals(19, dashboard.totals().totalViews());
        assertEquals(11, dashboard.totals().totalLikes());
        assertEquals(8, dashboard.totals().totalComments());
        assertEquals(6, dashboard.totals().totalFavorites());
        assertEquals(5, dashboard.totals().totalWorks());
        assertEquals("REJECTED", dashboard.pendingItems().getFirst().status());
        CreatorDashboardView.Item draft = dashboard.recentItems().stream()
                .filter(item -> item.title().equals("Draft")).findFirst().orElseThrow();
        assertEquals(0, draft.views());
        assertEquals(0, draft.favorites());
        assertTrue(dashboard.recentItems().stream().noneMatch(item -> item.title().equals("Other owner")));
    }

    @Test
    void dashboardLimitsListsAndOrdersTopPublishedWorksByViewsThenLikes() {
        for (int i = 1; i <= 8; i++) {
            String status = i <= 2 ? "PUBLISHED" : (i == 3 ? "DRAFT" : "REJECTED");
            long views = i == 1 ? 100 : (i == 2 ? 50 : i);
            long likes = i == 1 ? 1 : (i == 2 ? 20 : i);
            insertArticle(i, OWNER_ID, "VIDEO", status, "Work " + i, i, stats(views, likes, i, i));
        }

        CreatorDashboardView.Dashboard dashboard = service.dashboard(OWNER_ID);

        assertEquals(6, dashboard.pendingItems().size());
        assertTrue(dashboard.pendingItems().stream().limit(5).allMatch(item -> item.status().equals("REJECTED")));
        assertEquals(6, dashboard.recentItems().size());
        assertEquals(2, dashboard.topItems().size());
        assertEquals("Work 1", dashboard.topItems().getFirst().title());
        assertEquals("Work 2", dashboard.topItems().get(1).title());
    }

    @Test
    void worksPaginatesFiltersAndSortsOnServer() {
        insertArticle(1, OWNER_ID, "VIDEO", "PUBLISHED", "Video high views", 1, stats(100, 1, 0, 0));
        insertArticle(2, OWNER_ID, "VIDEO", "PUBLISHED", "Video high likes", 2, stats(10, 50, 0, 0));
        insertArticle(3, OWNER_ID, "MUSIC", "PUBLISHED", "Music", 3, stats(200, 100, 0, 0));
        insertArticle(4, OWNER_ID, "VIDEO", "DRAFT", "Draft", 4, stats(300, 300, 0, 0));
        insertArticle(5, OTHER_OWNER_ID, "VIDEO", "PUBLISHED", "Other", 5, stats(999, 999, 0, 0));

        var viewsPageOne = service.works(
                OWNER_ID, ArticleType.VIDEO, ArticleStatus.PUBLISHED, WorkSort.VIEWS, 1, 1);
        var viewsPageTwo = service.works(
                OWNER_ID, ArticleType.VIDEO, ArticleStatus.PUBLISHED, WorkSort.VIEWS, 2, 1);
        var likes = service.works(
                OWNER_ID, ArticleType.VIDEO, ArticleStatus.PUBLISHED, WorkSort.LIKES, 1, 20);
        var updated = service.works(OWNER_ID, null, null, WorkSort.UPDATED, 1, 20);

        assertEquals(2, viewsPageOne.totalElements());
        assertEquals(2, viewsPageOne.totalPages());
        assertEquals("Video high views", viewsPageOne.content().getFirst().title());
        assertEquals("Video high likes", viewsPageTwo.content().getFirst().title());
        assertEquals("Video high likes", likes.content().getFirst().title());
        assertEquals("Draft", updated.content().getFirst().title());
        assertNull(updated.content().getFirst().coverUrl());
        assertTrue(updated.content().stream().noneMatch(item -> item.title().equals("Other")));
    }

    @Test
    void resolvesExplicitCoverAndTypeSpecificFallbackCovers() {
        long explicitCoverId = insertMediaAsset(1, OWNER_ID);
        long galleryImageId = insertMediaAsset(2, OWNER_ID);
        insertArticle(1, OWNER_ID, "VIDEO", "PUBLISHED", "Explicit cover video", 1, stats(10, 1, 0, 0), explicitCoverId);
        insertArticle(2, OWNER_ID, "GALLERY", "DRAFT", "Fallback gallery cover", 2, null, null);
        long galleryArticleId = ARTICLE_ID_BASE + 2;
        jdbc.update("""
                INSERT INTO content.gallery_article (article_id, layout_style)
                VALUES (?, 'MASONRY')
                """, galleryArticleId);
        jdbc.update("""
                INSERT INTO content.gallery_image (article_id, image_asset_id, position, title)
                VALUES (?, ?, 0, 'Cover image')
                """, galleryArticleId, galleryImageId);

        var worksPage = service.works(OWNER_ID, null, null, WorkSort.UPDATED, 1, 20);
        CreatorDashboardView.Dashboard dashboard = service.dashboard(OWNER_ID);

        assertEquals("/api/v1/media/" + galleryImageId + "/content", worksPage.content().get(0).coverUrl());
        assertEquals("/api/v1/media/" + explicitCoverId + "/content", worksPage.content().get(1).coverUrl());
        assertEquals("/api/v1/media/" + galleryImageId + "/content", dashboard.recentItems().get(0).coverUrl());
        assertEquals("/api/v1/media/" + explicitCoverId + "/content", dashboard.topItems().getFirst().coverUrl());
    }

    @Test
    void worksFiltersByEscapedCaseInsensitiveKeywordAcrossTitleAndSummary() {
        insertArticle(1, OWNER_ID, "VIDEO", "PUBLISHED", "Alpha 100%_! Guide", 1, stats(10, 1, 0, 0));
        insertArticle(2, OWNER_ID, "VIDEO", "PUBLISHED", "Alpha 100X Guide", 2, stats(20, 2, 0, 0));
        insertArticle(3, OWNER_ID, "MUSIC", "DRAFT", "Plain Title", 3, stats(30, 3, 0, 0));
        jdbc.update("UPDATE content.article SET summary = ? WHERE id = ?",
                "Contains Special_Token!50% inside summary", ARTICLE_ID_BASE + 3);
        insertArticle(4, OTHER_OWNER_ID, "VIDEO", "PUBLISHED", "Alpha 100%_! Guide", 4, stats(999, 999, 0, 0));

        var literalWildcard = service.works(OWNER_ID, null, null, "100%_!", WorkSort.UPDATED, 1, 20);
        assertEquals(1, literalWildcard.totalElements());
        assertEquals("Alpha 100%_! Guide", literalWildcard.content().getFirst().title());

        var summaryMatch = service.works(OWNER_ID, ArticleType.MUSIC, ArticleStatus.DRAFT,
                "  special_token!50% ", WorkSort.UPDATED, 1, 20);
        assertEquals(1, summaryMatch.totalElements());
        assertEquals("Plain Title", summaryMatch.content().getFirst().title());

        var blankKeyword = service.works(OWNER_ID, ArticleType.VIDEO, ArticleStatus.PUBLISHED,
                "   ", WorkSort.VIEWS, 1, 20);
        assertEquals(2, blankKeyword.totalElements());
        assertEquals("Alpha 100X Guide", blankKeyword.content().getFirst().title());
    }

    @Test
    void worksKeywordHandlesNullSummariesAndCaseInsensitiveTitleAndSummary() {
        insertArticle(1, OWNER_ID, "VIDEO", "PUBLISHED", "NullSummary TitleMatch", 1, stats(10, 1, 0, 0));
        jdbc.update("UPDATE content.article SET summary = NULL WHERE id = ?", ARTICLE_ID_BASE + 1);
        insertArticle(2, OWNER_ID, "VIDEO", "PUBLISHED", "NullSummary Other", 2, stats(20, 2, 0, 0));
        jdbc.update("UPDATE content.article SET summary = NULL WHERE id = ?", ARTICLE_ID_BASE + 2);
        insertArticle(3, OWNER_ID, "MUSIC", "PUBLISHED", "Unrelated Heading", 3, stats(30, 3, 0, 0));
        jdbc.update("UPDATE content.article SET summary = ? WHERE id = ?",
                "UniqueSummary_Needle%42", ARTICLE_ID_BASE + 3);

        var titleMatchWithNullSummary = service.works(OWNER_ID, null, null, "titlematch", WorkSort.UPDATED, 1, 20);
        assertEquals(1, titleMatchWithNullSummary.totalElements());
        assertEquals("NullSummary TitleMatch", titleMatchWithNullSummary.content().getFirst().title());
        assertNull(titleMatchWithNullSummary.content().getFirst().summary());

        var summaryMatchIgnoringNullSummaries = service.works(
                OWNER_ID, null, null, "UNIQUESUMMARY_needle%42", WorkSort.UPDATED, 1, 20);
        assertEquals(1, summaryMatchIgnoringNullSummaries.totalElements());
        assertEquals("Unrelated Heading", summaryMatchIgnoringNullSummaries.content().getFirst().title());

        var noMatch = service.works(OWNER_ID, null, null, "nonexistent_token", WorkSort.UPDATED, 1, 20);
        assertEquals(0, noMatch.totalElements());
        assertTrue(noMatch.content().isEmpty());
    }

    @Test
    void worksSkipsCountQueryOnShortFirstPageAndRunsCountOnFullOrLaterPages() {
        var executedSql = new ArrayList<String>();
        CreatorDashboardQueryService countingService = new CreatorDashboardQueryService(
                new JdbcCreatorDashboardReader(new NamedParameterJdbcTemplate(
                        countingDataSource(PostgresIntegrationDatabase.dataSource(), executedSql))));

        insertArticle(1, OWNER_ID, "VIDEO", "PUBLISHED", "Work A", 1, stats(10, 5, 1, 1));
        insertRevision(ARTICLE_ID_BASE + 1, "DRAFT", null);
        insertArticle(2, OWNER_ID, "VIDEO", "PUBLISHED", "Work B", 2, stats(20, 15, 2, 2));
        insertRevision(ARTICLE_ID_BASE + 2, "IN_REVIEW", null);
        insertArticle(3, OWNER_ID, "VIDEO", "PUBLISHED", "Work C", 3, null);

        // Short first page (3 < 20): skips SELECT COUNT(*)
        executedSql.clear();
        var shortFirstPage = countingService.works(OWNER_ID, null, null, WorkSort.UPDATED, 1, 20);
        assertEquals(1, executedSql.size());
        assertEquals(3, shortFirstPage.totalElements());
        assertEquals(1, shortFirstPage.totalPages());
        assertEquals("Work C", shortFirstPage.content().get(0).title());
        assertNull(shortFirstPage.content().get(0).revisionStatus());
        assertEquals(0L, shortFirstPage.content().get(0).views());
        assertEquals("Work B", shortFirstPage.content().get(1).title());
        assertEquals("IN_REVIEW", shortFirstPage.content().get(1).revisionStatus());
        assertEquals(20L, shortFirstPage.content().get(1).views());
        assertEquals("Work A", shortFirstPage.content().get(2).title());
        assertEquals("DRAFT", shortFirstPage.content().get(2).revisionStatus());

        // Empty first page (0 < 20): skips SELECT COUNT(*)
        executedSql.clear();
        var emptyFirstPage = countingService.works(OWNER_ID, ArticleType.MUSIC, null, WorkSort.UPDATED, 1, 20);
        assertEquals(1, executedSql.size());
        assertEquals(0, emptyFirstPage.totalElements());
        assertTrue(emptyFirstPage.content().isEmpty());

        // Full first page (2 == 2): runs SELECT COUNT(*) for exact total
        executedSql.clear();
        var fullFirstPage = countingService.works(OWNER_ID, null, null, WorkSort.VIEWS, 1, 2);
        assertEquals(2, executedSql.size());
        assertEquals(3, fullFirstPage.totalElements());
        assertEquals(2, fullFirstPage.totalPages());
        assertEquals("Work B", fullFirstPage.content().get(0).title());
        assertEquals("IN_REVIEW", fullFirstPage.content().get(0).revisionStatus());
        assertEquals("Work A", fullFirstPage.content().get(1).title());
        assertEquals("DRAFT", fullFirstPage.content().get(1).revisionStatus());

        // Page 2 (offset > 0): runs SELECT COUNT(*) even when items.size() < pageSize
        executedSql.clear();
        var secondPage = countingService.works(OWNER_ID, null, null, WorkSort.LIKES, 2, 2);
        assertEquals(2, executedSql.size());
        assertEquals(3, secondPage.totalElements());
        assertEquals(1, secondPage.content().size());
        assertEquals("Work C", secondPage.content().getFirst().title());
        assertEquals(0L, secondPage.content().getFirst().likes());
    }

    @Test
    void dashboardItemsDeferredJoinsPreserveRevisionStatusStatsAndSectionOrdering() {
        insertArticle(1, OWNER_ID, "VIDEO", "PUBLISHED", "Top with rev", 1, stats(100, 10, 2, 3));
        insertRevision(ARTICLE_ID_BASE + 1, "DRAFT", null);
        insertArticle(2, OWNER_ID, "MUSIC", "PUBLISHED", "Top tie higher likes", 2, stats(50, 20, 1, 1));
        insertArticle(3, OWNER_ID, "GALLERY", "PUBLISHED", "Top tie lower likes", 3, stats(50, 5, 4, 2));
        insertRevision(ARTICLE_ID_BASE + 3, "REJECTED", "Fix tags");
        insertArticle(4, OWNER_ID, "LITERATURE", "DRAFT", "Recent draft no stats", 4, null);

        CreatorDashboardView.Dashboard dashboard = service.dashboard(OWNER_ID);

        // PENDING: REJECTED revision first, then DRAFT article and DRAFT revision ordered by updated_at DESC
        assertEquals(3, dashboard.pendingItems().size());
        assertEquals("Top tie lower likes", dashboard.pendingItems().get(0).title());
        assertEquals("REJECTED", dashboard.pendingItems().get(0).revisionStatus());
        assertEquals(50L, dashboard.pendingItems().get(0).views());
        assertEquals("Recent draft no stats", dashboard.pendingItems().get(1).title());
        assertEquals(0L, dashboard.pendingItems().get(1).views());
        assertEquals("Top with rev", dashboard.pendingItems().get(2).title());
        assertEquals("DRAFT", dashboard.pendingItems().get(2).revisionStatus());
        assertEquals(100L, dashboard.pendingItems().get(2).views());

        // RECENT: ordered by updated_at DESC with deferred stats and revisionStatus populated
        assertEquals(4, dashboard.recentItems().size());
        assertEquals("Recent draft no stats", dashboard.recentItems().get(0).title());
        assertNull(dashboard.recentItems().get(0).revisionStatus());
        assertEquals("Top tie lower likes", dashboard.recentItems().get(1).title());
        assertEquals("REJECTED", dashboard.recentItems().get(1).revisionStatus());
        assertEquals(50L, dashboard.recentItems().get(1).views());
        assertEquals("Top with rev", dashboard.recentItems().get(3).title());
        assertEquals("DRAFT", dashboard.recentItems().get(3).revisionStatus());

        // TOP: PUBLISHED ordered by views DESC, likes DESC, id DESC with deferred revisionStatus populated
        assertEquals(3, dashboard.topItems().size());
        assertEquals("Top with rev", dashboard.topItems().get(0).title());
        assertEquals("DRAFT", dashboard.topItems().get(0).revisionStatus());
        assertEquals("Top tie higher likes", dashboard.topItems().get(1).title());
        assertNull(dashboard.topItems().get(1).revisionStatus());
        assertEquals("Top tie lower likes", dashboard.topItems().get(2).title());
        assertEquals("REJECTED", dashboard.topItems().get(2).revisionStatus());
    }

    @Test
    void dashboardExecutesAtMostTwoSqlStatementsAndHandlesEmptyCatalogAndRevisions() {
        var executedSql = new ArrayList<String>();
        CreatorDashboardQueryService countingService = new CreatorDashboardQueryService(
                new JdbcCreatorDashboardReader(new NamedParameterJdbcTemplate(
                        countingDataSource(PostgresIntegrationDatabase.dataSource(), executedSql))));

        // Empty catalog: zeroed totals, zero-filled status/type maps, empty lists, <= 2 SQL statements
        CreatorDashboardView.Dashboard emptyDashboard = countingService.dashboard(OWNER_ID);
        assertEquals(2, executedSql.size());
        assertEquals(0, emptyDashboard.totals().totalWorks());
        assertEquals(0, emptyDashboard.totals().totalViews());
        assertEquals(0, emptyDashboard.totals().totalLikes());
        assertEquals(0, emptyDashboard.totals().totalComments());
        assertEquals(0, emptyDashboard.totals().totalFavorites());
        for (ArticleStatus status : ArticleStatus.values()) {
            assertEquals(0L, emptyDashboard.statusCounts().get(status.name()));
        }
        for (ArticleType type : ArticleType.values()) {
            assertEquals(0L, emptyDashboard.publishedByType().get(type.name()));
        }
        assertTrue(emptyDashboard.pendingItems().isEmpty());
        assertTrue(emptyDashboard.recentItems().isEmpty());
        assertTrue(emptyDashboard.topItems().isEmpty());

        // Seed articles with missing stats and PUBLISHED works with DRAFT / IN_REVIEW / REJECTED revisions
        insertArticle(1, OWNER_ID, "VIDEO", "PUBLISHED", "Pub with draft rev", 1, null);
        insertRevision(ARTICLE_ID_BASE + 1, "DRAFT", null);

        insertArticle(2, OWNER_ID, "MUSIC", "PUBLISHED", "Pub with review rev", 2, stats(15, 4, 2, 1));
        insertRevision(ARTICLE_ID_BASE + 2, "IN_REVIEW", null);

        insertArticle(3, OWNER_ID, "GALLERY", "PUBLISHED", "Pub with rejected rev", 3, stats(30, 8, 3, 2));
        insertRevision(ARTICLE_ID_BASE + 3, "REJECTED", "Needs cover update");

        insertArticle(4, OWNER_ID, "LITERATURE", "REJECTED", "Rejected work", 4, null);
        insertArticle(5, OWNER_ID, "GAME", "DRAFT", "Draft work", 5, stats(5, 1, 0, 0));

        executedSql.clear();
        CreatorDashboardView.Dashboard dashboard = countingService.dashboard(OWNER_ID);

        assertEquals(2, executedSql.size());
        assertEquals(3L, dashboard.statusCounts().get("PUBLISHED"));
        assertEquals(1L, dashboard.statusCounts().get("REJECTED"));
        assertEquals(1L, dashboard.statusCounts().get("DRAFT"));
        assertEquals(0L, dashboard.statusCounts().get("IN_REVIEW"));
        assertEquals(0L, dashboard.statusCounts().get("ARCHIVED"));
        assertEquals(1L, dashboard.publishedByType().get("VIDEO"));
        assertEquals(1L, dashboard.publishedByType().get("MUSIC"));
        assertEquals(1L, dashboard.publishedByType().get("GALLERY"));
        assertEquals(0L, dashboard.publishedByType().get("LITERATURE"));
        assertEquals(5L, dashboard.totals().totalWorks());
        assertEquals(50L, dashboard.totals().totalViews());
        assertEquals(13L, dashboard.totals().totalLikes());
        assertEquals(5L, dashboard.totals().totalComments());
        assertEquals(3L, dashboard.totals().totalFavorites());

        // pendingItems prioritizes REJECTED article / REJECTED revision first (ordered by updated_at DESC)
        assertEquals(5, dashboard.pendingItems().size());
        assertEquals("Rejected work", dashboard.pendingItems().get(0).title());
        assertNull(dashboard.pendingItems().get(0).revisionStatus());
        assertEquals("Pub with rejected rev", dashboard.pendingItems().get(1).title());
        assertEquals("REJECTED", dashboard.pendingItems().get(1).revisionStatus());
        assertEquals("Draft work", dashboard.pendingItems().get(2).title());
        assertEquals("Pub with review rev", dashboard.pendingItems().get(3).title());
        assertEquals("IN_REVIEW", dashboard.pendingItems().get(3).revisionStatus());
        assertEquals("Pub with draft rev", dashboard.pendingItems().get(4).title());
        assertEquals("DRAFT", dashboard.pendingItems().get(4).revisionStatus());
        assertEquals(0L, dashboard.pendingItems().get(4).views());
    }

    @Test
    void dashboardAndWorksUseAuthorUpdatedIndexWithoutWindowAggOnSeededCatalog() {
        var executedSql = new ArrayList<String>();
        CreatorDashboardQueryService countingService = new CreatorDashboardQueryService(
                new JdbcCreatorDashboardReader(new NamedParameterJdbcTemplate(
                        countingDataSource(PostgresIntegrationDatabase.dataSource(), executedSql))));

        String[] types = {"VIDEO", "MUSIC", "GALLERY", "LITERATURE", "GAME"};
        String[] statuses = {"PUBLISHED", "DRAFT", "IN_REVIEW", "REJECTED", "ARCHIVED"};
        for (int i = 1; i <= 500; i++) {
            String type = types[i % types.length];
            String status = statuses[i % statuses.length];
            long[] s = (i % 10 == 0) ? null : stats(i * 17L % 5000, i * 13L % 1000, i % 50, i % 200);
            insertArticle(i, OWNER_ID, type, status, "Seeded work " + i, i, s);
        }
        jdbc.execute("ANALYZE content.article");
        jdbc.execute("ANALYZE content.article_stat");
        jdbc.execute("ANALYZE content.article_revision");

        for (int i = 0; i < 5; i++) {
            countingService.dashboard(OWNER_ID);
        }
        executedSql.clear();
        CreatorDashboardView.Dashboard dashboard = countingService.dashboard(OWNER_ID);
        assertEquals(2, executedSql.size());
        assertEquals(500L, dashboard.totals().totalWorks());
        assertEquals(6, dashboard.pendingItems().size());
        assertEquals(6, dashboard.recentItems().size());
        assertEquals(5, dashboard.topItems().size());
        assertEquals("Seeded work 500", dashboard.recentItems().getFirst().title());

        List<String> dashboardQueries = List.copyOf(executedSql);

        // Verify EXPLAIN (ANALYZE, BUFFERS) for both consolidated dashboard queries
        String summaryExplainSql = bindExplainParams(dashboardQueries.get(0), OWNER_ID);
        String summaryPlan = String.join("\n",
                jdbc.queryForList("EXPLAIN (ANALYZE, BUFFERS) " + summaryExplainSql, String.class));
        assertFalse(summaryPlan.contains("WindowAgg"), "Summary query should not use WindowAgg:\n" + summaryPlan);

        String itemsExplainSql = bindExplainParams(dashboardQueries.get(1),
                OWNER_ID, OWNER_ID, 6, OWNER_ID, 6, OWNER_ID, 6, 6, OWNER_ID, 6, 5);
        String itemsPlan = String.join("\n",
                jdbc.queryForList("EXPLAIN (ANALYZE, BUFFERS) " + itemsExplainSql, String.class));
        assertFalse(itemsPlan.contains("WindowAgg"), "Dashboard items query should not use WindowAgg:\n" + itemsPlan);
        assertTrue(itemsPlan.contains("idx_article_author_updated"),
                "Recent items branch should use idx_article_author_updated:\n" + itemsPlan);
        assertTrue(itemsPlan.contains("idx_article_author_status_updated"),
                "Pending and published branches should use idx_article_author_status_updated:\n" + itemsPlan);
        assertEquals(1, countOccurrences(itemsPlan, " on article_stat "),
                "Dashboard items query should scan article_stat only once:\n" + itemsPlan);
        assertEquals(1, countOccurrences(itemsPlan, " on article_revision "),
                "Dashboard items query should scan article_revision only once:\n" + itemsPlan);
        assertFalse(itemsPlan.contains("SubPlan"),
                "Dashboard items query should not use correlated SubPlan for fallback covers:\n" + itemsPlan);

        // Verify unfiltered works query sorted by UPDATED also uses idx_article_author_updated without WindowAgg
        executedSql.clear();
        var worksPage = countingService.works(OWNER_ID, null, null, WorkSort.UPDATED, 1, 20);
        assertEquals(20, worksPage.content().size());
        assertEquals("Seeded work 500", worksPage.content().getFirst().title());
        String worksExplainSql = bindExplainParams(executedSql.getFirst(), OWNER_ID, 20, 0);
        String worksPlan = String.join("\n",
                jdbc.queryForList("EXPLAIN (ANALYZE, BUFFERS) " + worksExplainSql, String.class));
        assertFalse(worksPlan.contains("WindowAgg"), "Works query should not use WindowAgg:\n" + worksPlan);
        assertTrue(worksPlan.contains("idx_article_author_updated"),
                "Unfiltered works UPDATED query should use idx_article_author_updated:\n" + worksPlan);
        assertFalse(worksPlan.contains("SubPlan"),
                "Works UPDATED query should not use correlated SubPlan for fallback covers:\n" + worksPlan);

        // Verify works query sorted by VIEWS also avoids correlated SubPlan for fallback covers
        executedSql.clear();
        var worksByViews = countingService.works(OWNER_ID, null, null, WorkSort.VIEWS, 1, 20);
        assertEquals(20, worksByViews.content().size());
        String viewsExplainSql = bindExplainParams(executedSql.getFirst(), OWNER_ID, 20, 0);
        String viewsPlan = String.join("\n",
                jdbc.queryForList("EXPLAIN (ANALYZE, BUFFERS) " + viewsExplainSql, String.class));
        assertFalse(viewsPlan.contains("SubPlan"),
                "Works VIEWS query should not use correlated SubPlan for fallback covers:\n" + viewsPlan);
    }

    @Test
    void batchedFallbackCoversMatchEffectiveCoverSemanticsAcrossAllTypesAndSorts() {
        long explicitCoverId = insertMediaAsset(10, OWNER_ID);
        long videoAssetId = insertMediaAsset(11, OWNER_ID);
        long videoPosterFirstId = insertMediaAsset(12, OWNER_ID);
        long videoPosterSecondId = insertMediaAsset(13, OWNER_ID);
        long audioAssetId = insertMediaAsset(14, OWNER_ID);
        long musicCoverFirstId = insertMediaAsset(15, OWNER_ID);
        long musicCoverSecondId = insertMediaAsset(16, OWNER_ID);
        long galleryImageId = insertMediaAsset(17, OWNER_ID);
        long galleryThumbId = insertMediaAsset(18, OWNER_ID);
        long galleryFallbackOnlyImageId = insertMediaAsset(19, OWNER_ID);

        // 1. VIDEO without explicit cover: picks episode with lowest (position, id)
        insertArticle(1, OWNER_ID, "VIDEO", "PUBLISHED", "Video fallback", 1, stats(100, 10, 1, 1), null);
        insertRevision(ARTICLE_ID_BASE + 1, "REJECTED", "Check poster");
        jdbc.update("INSERT INTO content.video_article (article_id) VALUES (?)", ARTICLE_ID_BASE + 1);
        jdbc.update("""
                INSERT INTO content.video_episode (article_id, title, position, video_asset_id, poster_asset_id)
                VALUES (?, 'Ep 2', 1, ?, ?), (?, 'Ep 1', 0, ?, ?)
                """, ARTICLE_ID_BASE + 1, videoAssetId, videoPosterSecondId,
                ARTICLE_ID_BASE + 1, videoAssetId, videoPosterFirstId);

        // 2. VIDEO whose first episode has NULL poster: stays null even if second episode has a poster
        insertArticle(2, OWNER_ID, "VIDEO", "DRAFT", "Video null first poster", 2, stats(20, 2, 0, 0), null);
        jdbc.update("INSERT INTO content.video_article (article_id) VALUES (?)", ARTICLE_ID_BASE + 2);
        jdbc.update("""
                INSERT INTO content.video_episode (article_id, title, position, video_asset_id, poster_asset_id)
                VALUES (?, 'Ep 1', 0, ?, NULL), (?, 'Ep 2', 1, ?, ?)
                """, ARTICLE_ID_BASE + 2, videoAssetId, ARTICLE_ID_BASE + 2, videoAssetId, videoPosterSecondId);

        // 3. MUSIC without explicit cover: picks track with lowest (position, id)
        insertArticle(3, OWNER_ID, "MUSIC", "PUBLISHED", "Music fallback", 3, stats(80, 30, 2, 2), null);
        jdbc.update("INSERT INTO content.music_article (article_id) VALUES (?)", ARTICLE_ID_BASE + 3);
        jdbc.update("""
                INSERT INTO content.music_track (
                    article_id, title, track_number, position, audio_asset_id, cover_asset_id
                ) VALUES (?, 'Track 2', 2, 1, ?, ?), (?, 'Track 1', 1, 0, ?, ?)
                """, ARTICLE_ID_BASE + 3, audioAssetId, musicCoverSecondId,
                ARTICLE_ID_BASE + 3, audioAssetId, musicCoverFirstId);

        // 4. GALLERY without explicit cover: prefers thumbnail_asset_id over image_asset_id on first image
        insertArticle(4, OWNER_ID, "GALLERY", "IN_REVIEW", "Gallery thumb fallback", 4, stats(60, 20, 3, 1), null);
        jdbc.update("INSERT INTO content.gallery_article (article_id, layout_style) VALUES (?, 'GRID')",
                ARTICLE_ID_BASE + 4);
        jdbc.update("""
                INSERT INTO content.gallery_image (article_id, image_asset_id, thumbnail_asset_id, position, title)
                VALUES (?, ?, ?, 0, 'First'), (?, ?, NULL, 1, 'Second')
                """, ARTICLE_ID_BASE + 4, galleryImageId, galleryThumbId,
                ARTICLE_ID_BASE + 4, galleryFallbackOnlyImageId);

        // 5. VIDEO with explicit cover: explicit cover takes precedence over episode poster
        insertArticle(5, OWNER_ID, "VIDEO", "PUBLISHED", "Video explicit", 5, stats(50, 50, 0, 0), explicitCoverId);
        jdbc.update("INSERT INTO content.video_article (article_id) VALUES (?)", ARTICLE_ID_BASE + 5);
        jdbc.update("""
                INSERT INTO content.video_episode (article_id, title, position, video_asset_id, poster_asset_id)
                VALUES (?, 'Ep 1', 0, ?, ?)
                """, ARTICLE_ID_BASE + 5, videoAssetId, videoPosterSecondId);

        CreatorDashboardView.Dashboard dashboard = service.dashboard(OWNER_ID);
        var updatedWorks = service.works(OWNER_ID, null, null, WorkSort.UPDATED, 1, 20).content();
        var viewsWorks = service.works(OWNER_ID, null, null, WorkSort.VIEWS, 1, 20).content();
        var likesWorks = service.works(OWNER_ID, null, null, WorkSort.LIKES, 1, 20).content();

        assertEquals("/api/v1/media/" + videoPosterFirstId + "/content",
                findByTitle(dashboard.pendingItems(), "Video fallback").coverUrl());
        assertEquals("/api/v1/media/" + videoPosterFirstId + "/content",
                findByTitle(dashboard.topItems(), "Video fallback").coverUrl());
        assertEquals("/api/v1/media/" + musicCoverFirstId + "/content",
                findByTitle(dashboard.topItems(), "Music fallback").coverUrl());
        assertEquals("/api/v1/media/" + galleryThumbId + "/content",
                findByTitle(dashboard.pendingItems(), "Gallery thumb fallback").coverUrl());
        assertEquals("/api/v1/media/" + explicitCoverId + "/content",
                findByTitle(dashboard.topItems(), "Video explicit").coverUrl());
        assertNull(findByTitle(dashboard.pendingItems(), "Video null first poster").coverUrl());

        for (List<CreatorDashboardView.Item> page : List.of(updatedWorks, viewsWorks, likesWorks)) {
            assertEquals("/api/v1/media/" + videoPosterFirstId + "/content",
                    findByTitle(page, "Video fallback").coverUrl());
            assertNull(findByTitle(page, "Video null first poster").coverUrl());
            assertEquals("/api/v1/media/" + musicCoverFirstId + "/content",
                    findByTitle(page, "Music fallback").coverUrl());
            assertEquals("/api/v1/media/" + galleryThumbId + "/content",
                    findByTitle(page, "Gallery thumb fallback").coverUrl());
            assertEquals("/api/v1/media/" + explicitCoverId + "/content",
                    findByTitle(page, "Video explicit").coverUrl());
        }
    }

    private static CreatorDashboardView.Item findByTitle(List<CreatorDashboardView.Item> items, String title) {
        return items.stream().filter(item -> item.title().equals(title)).findFirst().orElseThrow();
    }

    private static int countOccurrences(String text, String needle) {
        int count = 0;
        int fromIndex = 0;
        while ((fromIndex = text.indexOf(needle, fromIndex)) >= 0) {
            count++;
            fromIndex += needle.length();
        }
        return count;
    }

    private void insertRevision(long articleId, String status, String rejectionReason) {
        OffsetDateTime submittedAt = "IN_REVIEW".equals(status)
                ? OffsetDateTime.parse("2026-07-10T00:00:00Z")
                : null;
        jdbc.update("""
                INSERT INTO content.article_revision (
                    article_id, status, content, rejection_reason, submitted_at
                ) VALUES (?, ?, '{}'::jsonb, ?, ?)
                """, articleId, status, rejectionReason, submittedAt);
    }

    private static String bindExplainParams(String sql, long... params) {
        StringBuilder sb = new StringBuilder(sql.length() + 64);
        int paramIdx = 0;
        for (int i = 0; i < sql.length(); i++) {
            char ch = sql.charAt(i);
            if (ch == '?' && paramIdx < params.length) {
                sb.append(params[paramIdx++]);
            } else {
                sb.append(ch);
            }
        }
        return sb.toString();
    }

    private static DataSource countingDataSource(DataSource delegate, List<String> executedSql) {
        return (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    Object result = method.invoke(delegate, args);
                    if ("getConnection".equals(method.getName()) && result instanceof Connection conn) {
                        return wrapConnection(conn, executedSql);
                    }
                    return result;
                });
    }

    private static Connection wrapConnection(Connection delegate, List<String> executedSql) {
        return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    Object result = method.invoke(delegate, args);
                    if ("prepareStatement".equals(method.getName()) && args != null && args.length > 0
                            && args[0] instanceof String sql && result instanceof PreparedStatement ps) {
                        return wrapStatement(ps, sql, executedSql);
                    }
                    return result;
                });
    }

    private static PreparedStatement wrapStatement(
            PreparedStatement delegate, String sql, List<String> executedSql) {
        return (PreparedStatement) Proxy.newProxyInstance(
                PreparedStatement.class.getClassLoader(),
                new Class<?>[]{PreparedStatement.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("execute".equals(name) || "executeQuery".equals(name) || "executeUpdate".equals(name)) {
                        executedSql.add(sql);
                    }
                    return method.invoke(delegate, args);
                });
    }

    private void insertUser(long id) {
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, username, nickname, password, status, role,
                    created_at, updated_at, version, token_version
                ) VALUES (?, ?, 'Creator Test', 'integration-test', 1, 'USER',
                          CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, id, "creator-dashboard-it-" + id);
    }

    private void insertArticle(
            int sequence,
            long ownerId,
            String type,
            String status,
            String title,
            int day,
            long[] stats
    ) {
        insertArticle(sequence, ownerId, type, status, title, day, stats, null);
    }

    private void insertArticle(
            int sequence,
            long ownerId,
            String type,
            String status,
            String title,
            int day,
            long[] stats,
            Long coverAssetId
    ) {
        long id = ARTICLE_ID_BASE + sequence + (ownerId == OTHER_OWNER_ID ? 100 : 0);
        articleIds.add(id);
        OffsetDateTime timestamp = OffsetDateTime.parse("2026-07-01T00:00:00Z").plusDays(day);
        jdbc.update("""
                INSERT INTO content.article (
                    id, author_id, article_type, status, visibility, title, summary,
                    cover_asset_id, body_html, published_at, created_at, updated_at
                ) VALUES (?, ?, ?, ?, 'PUBLIC', ?, ?, ?, '',
                          CASE WHEN ? = 'PUBLISHED' THEN ? ELSE NULL END, ?, ?)
                """, id, ownerId, type, status, title, title + " summary", coverAssetId, status,
                timestamp, timestamp, timestamp);
        if (stats != null) {
            jdbc.update("""
                    INSERT INTO content.article_stat (
                        article_id, view_count, like_count, comment_count, favorite_count
                    ) VALUES (?, ?, ?, ?, ?)
                    """, id, stats[0], stats[1], stats[2], stats[3]);
        }
    }

    private long insertMediaAsset(int sequence, long ownerId) {
        long assetId = ASSET_ID_BASE + sequence;
        jdbc.update("""
                INSERT INTO content.media_asset (
                    id, owner_id, storage_location_code, bucket_name, storage_key,
                    original_filename, media_kind, mime_type, byte_size, status
                ) VALUES (?, ?, 'local', '', ?, 'cover.png', 'IMAGE', 'image/png', 1024, 'READY')
                """, assetId, ownerId, "test/creator-cover-" + assetId + ".png");
        return assetId;
    }

    private void insertDeletedArticle(int sequence, long ownerId) {
        insertArticle(sequence, ownerId, "VIDEO", "DRAFT", "Deleted", sequence, stats(500, 500, 500, 500));
        jdbc.update("UPDATE content.article SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?",
                ARTICLE_ID_BASE + sequence);
    }

    private static long[] stats(long views, long likes, long comments, long favorites) {
        return new long[]{views, likes, comments, favorites};
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.article WHERE id >= ? AND id < ?", ARTICLE_ID_BASE, ARTICLE_ID_BASE + 1_000);
        jdbc.update("DELETE FROM content.media_asset WHERE id >= ? AND id < ?", ASSET_ID_BASE, ASSET_ID_BASE + 1_000);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?)", OWNER_ID, OTHER_OWNER_ID);
        articleIds.clear();
    }
}
