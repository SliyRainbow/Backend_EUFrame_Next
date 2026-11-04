package com.eypasoft.euframe.recommendation.history.adapter.out.persistence;

import com.eypasoft.euframe.recommendation.history.application.port.in.CoViewQuery.CoView;
import com.eypasoft.euframe.recommendation.history.domain.HistoryPosition;
import com.eypasoft.euframe.recommendation.history.domain.ViewedArticle;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 浏览历史在真 PostgreSQL 上：一条语句的新建或刷新、打开天数按业务日、倒序 keyset、删除与保留期、删账号级联、共同浏览统计。 */
class JdbcViewHistoryAdapterIntegrationTest {
    private static final long USER = 9_760_101L;
    private static final long OTHER = 9_760_102L;
    private static final long V1 = 9_760_103L;
    private static final long V2 = 9_760_104L;
    private static final long A1 = 9_760_201L;
    private static final long A2 = 9_760_202L;
    private static final long A3 = 9_760_203L;
    /** 北京时间 9 月 25 日 14:00；那一天的零点是 UTC 24 日 16:00 */
    private static final Instant NOW = Instant.parse("2026-09-25T06:00:00Z");
    private static final Instant START_OF_TODAY = Instant.parse("2026-09-24T16:00:00Z");

    private JdbcTemplate jdbc;
    private JdbcViewHistoryAdapter history;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        history = new JdbcViewHistoryAdapter(new NamedParameterJdbcTemplate(dataSource));
        cleanup();
        for (long user : List.of(USER, OTHER, V1, V2)) user(user);
        for (long article : List.of(A1, A2, A3)) article(article);
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void reopeningOnTheSameBusinessDayOnlyRefreshesTheTime() {
        history.upsert(USER, A1, NOW, START_OF_TODAY);
        history.upsert(USER, A1, NOW.plusSeconds(3600), START_OF_TODAY);

        assertThat(history.findRecent(USER, null, 10))
                .containsExactly(new ViewedArticle(A1, NOW.plusSeconds(3600), 1));
    }

    @Test
    void comingBackOnALaterBusinessDayCountsAnotherDay() {
        // 昨天北京时间 23:30 看过（UTC 24 日 15:30，在今天零点之前）
        history.upsert(USER, A1, START_OF_TODAY.minusSeconds(1800), START_OF_TODAY.minus(Duration.ofDays(1)));
        history.upsert(USER, A1, NOW, START_OF_TODAY);

        assertThat(history.findRecent(USER, null, 10)).containsExactly(new ViewedArticle(A1, NOW, 2));
    }

    @Test
    void aLateReportNeverMovesTheLatestViewBackwards() {
        history.upsert(USER, A1, NOW.plusSeconds(3600), START_OF_TODAY);
        history.upsert(USER, A1, NOW, START_OF_TODAY);

        assertThat(history.findRecent(USER, null, 10)).extracting(ViewedArticle::lastViewedAt)
                .containsExactly(NOW.plusSeconds(3600));
    }

    @Test
    void pagesNewestFirstWithTheArticleIdBreakingTies() {
        history.upsert(USER, A1, NOW, START_OF_TODAY);
        history.upsert(USER, A2, NOW, START_OF_TODAY);
        history.upsert(USER, A3, NOW.minusSeconds(60), START_OF_TODAY);
        history.upsert(OTHER, A1, NOW.plusSeconds(60), START_OF_TODAY);

        assertThat(ids(history.findRecent(USER, null, 10))).containsExactly(A2, A1, A3);
        assertThat(ids(history.findRecent(USER, new HistoryPosition(NOW, A2), 10))).containsExactly(A1, A3);
        assertThat(ids(history.findRecent(USER, null, 1))).containsExactly(A2);
    }

    @Test
    void removesOneEntryEverythingOrOnlyWhatIsPastRetention() {
        history.upsert(USER, A1, NOW.minus(Duration.ofDays(200)), START_OF_TODAY);
        history.upsert(USER, A2, NOW.minus(Duration.ofDays(190)), START_OF_TODAY);
        history.upsert(USER, A3, NOW, START_OF_TODAY);
        history.upsert(OTHER, A1, NOW, START_OF_TODAY);

        Instant cutoff = NOW.minus(Duration.ofDays(180));
        assertThat(history.deleteViewedBefore(cutoff, 1)).isEqualTo(1);
        assertThat(history.deleteViewedBefore(cutoff, 5)).isEqualTo(1);
        assertThat(history.deleteViewedBefore(cutoff, 5)).isZero();
        assertThat(ids(history.findRecent(USER, null, 10))).containsExactly(A3);

        assertThat(history.delete(USER, A3)).isTrue();
        assertThat(history.delete(USER, A3)).isFalse();
        history.upsert(USER, A2, NOW, START_OF_TODAY);
        assertThat(history.deleteAll(USER)).isEqualTo(1);
        // 别人的历史不受影响
        assertThat(ids(history.findRecent(OTHER, null, 10))).containsExactly(A1);
    }

    @Test
    void deletingTheAccountTakesItsPrivateHistoryWithIt() {
        history.upsert(OTHER, A1, NOW, START_OF_TODAY);

        jdbc.update("DELETE FROM identity.user_account WHERE id = ?", OTHER);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM recommendation.view_history WHERE user_id = ?",
                Integer.class, OTHER)).isZero();
    }

    @Test
    void coViewsCountSharedViewersOnBothSidesLeavingTheViewerOut() {
        // A1 的看客：OTHER、V1、V2 和查看者本人；OTHER 还看了 A2、A3，V1 还看了 A2，查看者本人还看了 A3
        viewed(USER, A1, 0);
        viewed(OTHER, A1, 1);
        viewed(V1, A1, 2);
        viewed(V2, A1, 3);
        viewed(OTHER, A2, 4);
        viewed(V1, A2, 5);
        viewed(OTHER, A3, 6);
        viewed(USER, A3, 7);

        assertThat(history.findCoViews(List.of(A1, A2), USER, 500, 10)).containsExactly(
                new CoView(A1, A2, 2, 3, 2),
                new CoView(A1, A3, 1, 3, 1),
                new CoView(A2, A1, 2, 2, 3),
                new CoView(A2, A3, 1, 2, 1));
        assertThat(history.findCoViews(List.of(A1), USER, 500, 1)).containsExactly(new CoView(A1, A2, 2, 3, 2));
        // 给 0 不排除任何人：查看者本人也算进 A1 与 A3 的看客
        assertThat(history.findCoViews(List.of(A1), 0, 500, 10)).containsExactly(
                new CoView(A1, A3, 2, 4, 2),
                new CoView(A1, A2, 2, 4, 2));
    }

    @Test
    void onlyTheMostRecentViewersOfASeedAreSampled() {
        // V1 是 A1 最早的看客：只取最近两位时他不在样本里，他看过的 A2 就少一个共同看客；
        // 种子一侧的人数按样本数，候选一侧按全部看客
        viewed(V1, A1, 0);
        viewed(OTHER, A1, 1);
        viewed(V2, A1, 2);
        viewed(V1, A2, 3);
        viewed(OTHER, A2, 4);
        viewed(OTHER, A3, 5);

        assertThat(history.findCoViews(List.of(A1), USER, 2, 10)).containsExactly(
                new CoView(A1, A3, 1, 2, 1),
                new CoView(A1, A2, 1, 2, 2));
    }

    private void viewed(long user, long article, int minutesLater) {
        history.upsert(user, article, NOW.plus(Duration.ofMinutes(minutesLater)), START_OF_TODAY);
    }

    private static List<Long> ids(List<ViewedArticle> rows) {
        return rows.stream().map(ViewedArticle::articleId).toList();
    }

    private void user(long id) {
        jdbc.update("""
                INSERT INTO identity.user_account (id, username, password, role, status,
                                                   created_at, updated_at, version, token_version)
                VALUES (?, ?, 'integration-test', 'USER', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, id, "view-history-" + id);
    }

    private void article(long id) {
        jdbc.update("""
                INSERT INTO content.article (id, author_id, article_type, status, visibility, title, body_html, published_at)
                VALUES (?, ?, 'LITERATURE', 'PUBLISHED', 'PUBLIC', 'History integration', '', CURRENT_TIMESTAMP)
                """, id, USER);
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.article WHERE author_id = ?", USER);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?, ?, ?)", USER, OTHER, V1, V2);
    }
}
