package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.application.port.in.GetCreatorDashboardUseCase.WorkSort;
import com.eypasoft.euframe.content.application.query.CreatorDashboardQueryService;
import com.eypasoft.euframe.content.application.query.CreatorDashboardView;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JdbcCreatorDashboardReaderIntegrationTest {
    private static final long OWNER_ID = 9_700_001L;
    private static final long OTHER_OWNER_ID = 9_700_002L;
    private static final long ARTICLE_ID_BASE = 9_710_000L;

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
        assertTrue(updated.content().stream().noneMatch(item -> item.title().equals("Other")));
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
        long id = ARTICLE_ID_BASE + sequence + (ownerId == OTHER_OWNER_ID ? 100 : 0);
        articleIds.add(id);
        OffsetDateTime timestamp = OffsetDateTime.parse("2026-07-01T00:00:00Z").plusDays(day);
        jdbc.update("""
                INSERT INTO content.article (
                    id, author_id, article_type, status, visibility, title, summary,
                    body_html, published_at, created_at, updated_at
                ) VALUES (?, ?, ?, ?, 'PUBLIC', ?, ?, '',
                          CASE WHEN ? = 'PUBLISHED' THEN ? ELSE NULL END, ?, ?)
                """, id, ownerId, type, status, title, title + " summary", status,
                timestamp, timestamp, timestamp);
        if (stats != null) {
            jdbc.update("""
                    INSERT INTO content.article_stat (
                        article_id, view_count, like_count, comment_count, favorite_count
                    ) VALUES (?, ?, ?, ?, ?)
                    """, id, stats[0], stats[1], stats[2], stats[3]);
        }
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
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?)", OWNER_ID, OTHER_OWNER_ID);
        articleIds.clear();
    }
}
