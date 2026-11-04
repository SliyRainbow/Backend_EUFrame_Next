package com.eypasoft.euframe.recommendation.feedback.adapter.out.persistence;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.recommendation.feedback.application.port.out.RecommendationFeedbackPort.Entry;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 不感兴趣的三张表在真 PostgreSQL 上：重复标记只刷新时间、只留最近 N 部、倒序分页、恢复、删除时级联。 */
class JdbcRecommendationFeedbackAdapterIntegrationTest {
    private static final long USER = 9_790_101L;
    private static final long AUTHOR = 9_790_102L;
    private static final long OTHER_AUTHOR = 9_790_103L;
    private static final long A1 = 9_790_201L;
    private static final long A2 = 9_790_202L;
    private static final long A3 = 9_790_203L;
    private static final long TAG_1 = 9_790_301L;
    private static final long TAG_2 = 9_790_302L;
    private static final Instant T0 = Instant.parse("2026-09-25T06:00:00Z");

    private JdbcTemplate jdbc;
    private JdbcRecommendationFeedbackAdapter feedback;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        feedback = new JdbcRecommendationFeedbackAdapter(new NamedParameterJdbcTemplate(dataSource));
        cleanup();
        for (long user : List.of(USER, AUTHOR, OTHER_AUTHOR)) user(user);
        for (long article : List.of(A1, A2, A3)) article(article);
        tag(TAG_1);
        tag(TAG_2);
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void dismissingAgainOnlyRefreshesTheTimeAndTheListPagesNewestFirst() {
        feedback.dismissArticle(USER, A1, T0);
        feedback.dismissArticle(USER, A2, T0.plusSeconds(60));
        feedback.dismissArticle(USER, A3, T0.plusSeconds(60));
        feedback.dismissArticle(USER, A1, T0.plusSeconds(120));

        PageResult<Entry> first = feedback.findDismissedArticles(USER, new PageWindow(0, 2));
        assertThat(first.content()).containsExactly(new Entry(A1, T0.plusSeconds(120)), new Entry(A3, T0.plusSeconds(60)));
        assertThat(first.totalElements()).isEqualTo(3);
        assertThat(feedback.findDismissedArticles(USER, new PageWindow(1, 2)).content())
                .containsExactly(new Entry(A2, T0.plusSeconds(60)));
        assertThat(feedback.recentDismissedArticleIds(USER, 2)).containsExactly(A1, A3);
        assertThat(feedback.recentDismissedArticleIds(OTHER_AUTHOR, 10)).isEmpty();
    }

    @Test
    void trimmingKeepsOnlyTheMostRecentOnes() {
        feedback.dismissArticle(USER, A1, T0);
        feedback.dismissArticle(USER, A2, T0.plusSeconds(60));
        feedback.dismissArticle(USER, A3, T0.plusSeconds(120));

        feedback.trimDismissedArticles(USER, 5);
        assertThat(feedback.recentDismissedArticleIds(USER, 10)).containsExactly(A3, A2, A1);

        feedback.trimDismissedArticles(USER, 2);
        assertThat(feedback.recentDismissedArticleIds(USER, 10)).containsExactly(A3, A2);
    }

    @Test
    void restoresOneWorkOrAllOfThem() {
        feedback.dismissArticle(USER, A1, T0);
        feedback.dismissArticle(USER, A2, T0);
        feedback.dismissArticle(OTHER_AUTHOR, A1, T0);

        feedback.restoreArticle(USER, A1);
        assertThat(feedback.recentDismissedArticleIds(USER, 10)).containsExactly(A2);

        assertThat(feedback.restoreAllArticles(USER)).isEqualTo(1);
        assertThat(feedback.restoreAllArticles(USER)).isZero();
        // 别人的不受影响
        assertThat(feedback.recentDismissedArticleIds(OTHER_AUTHOR, 10)).containsExactly(A1);
    }

    @Test
    void mutedAuthorsAndTagsListNewestFirstAndComeBackOneByOne() {
        feedback.muteAuthor(USER, AUTHOR, T0);
        feedback.muteAuthor(USER, OTHER_AUTHOR, T0.plusSeconds(60));
        feedback.muteAuthor(USER, AUTHOR, T0.plusSeconds(120));

        assertThat(feedback.findMutedAuthors(USER)).containsExactly(
                new Entry(AUTHOR, T0.plusSeconds(120)), new Entry(OTHER_AUTHOR, T0.plusSeconds(60)));
        assertThat(feedback.isAuthorMuted(USER, AUTHOR)).isTrue();
        feedback.unmuteAuthor(USER, AUTHOR);
        assertThat(feedback.isAuthorMuted(USER, AUTHOR)).isFalse();

        feedback.muteTag(USER, TAG_1, T0);
        feedback.muteTag(USER, TAG_2, T0.plusSeconds(60));
        assertThat(feedback.findMutedTags(USER)).extracting(Entry::id).containsExactly(TAG_2, TAG_1);
        feedback.unmuteTags(USER, List.of(TAG_2, 1L));
        feedback.unmuteTags(USER, List.of());
        assertThat(feedback.findMutedTags(USER)).extracting(Entry::id).containsExactly(TAG_1);
    }

    @Test
    void theTableRefusesMutingOneself() {
        assertThatThrownBy(() -> feedback.muteAuthor(USER, USER, T0)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void deletingTheTargetOrTheAccountTakesTheRowsWithIt() {
        feedback.dismissArticle(USER, A1, T0);
        feedback.muteTag(USER, TAG_1, T0);
        feedback.muteTag(USER, TAG_2, T0);
        feedback.muteAuthor(USER, OTHER_AUTHOR, T0);

        jdbc.update("DELETE FROM content.tag WHERE id = ?", TAG_1);
        assertThat(feedback.findMutedTags(USER)).extracting(Entry::id).containsExactly(TAG_2);

        jdbc.update("DELETE FROM identity.user_account WHERE id = ?", USER);
        assertThat(jdbc.queryForObject("""
                SELECT (SELECT count(*) FROM recommendation.dismissed_article WHERE user_id = ?)
                     + (SELECT count(*) FROM recommendation.muted_author WHERE user_id = ?)
                     + (SELECT count(*) FROM recommendation.muted_tag WHERE user_id = ?)
                """, Integer.class, USER, USER, USER)).isZero();
    }

    private void user(long id) {
        jdbc.update("""
                INSERT INTO identity.user_account (id, username, password, role, status,
                                                   created_at, updated_at, version, token_version)
                VALUES (?, ?, 'integration-test', 'USER', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, id, "feedback-" + id);
    }

    private void article(long id) {
        jdbc.update("""
                INSERT INTO content.article (id, author_id, article_type, status, visibility, title, body_html, published_at)
                VALUES (?, ?, 'LITERATURE', 'PUBLISHED', 'PUBLIC', 'Feedback integration', '', CURRENT_TIMESTAMP)
                """, id, AUTHOR);
    }

    private void tag(long id) {
        jdbc.update("INSERT INTO content.tag (id, name, normalized_name) VALUES (?, ?, ?)",
                id, "feedback-" + id, "feedback-" + id);
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.article WHERE author_id = ?", AUTHOR);
        jdbc.update("DELETE FROM content.tag WHERE id IN (?, ?)", TAG_1, TAG_2);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?, ?)", USER, AUTHOR, OTHER_AUTHOR);
    }
}
