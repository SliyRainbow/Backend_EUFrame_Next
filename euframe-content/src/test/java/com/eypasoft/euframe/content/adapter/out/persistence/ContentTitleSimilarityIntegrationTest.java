package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.ContentPolicyTestFixture;

import com.eypasoft.euframe.content.application.query.ContentRecommendationQueryService;
import com.eypasoft.euframe.content.application.query.TitleMatch;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 标题相近（推荐的标题一路、详情页相关推荐）与推荐理由里的短标题，在真 PostgreSQL 上验证：
 * 比之前先去掉方括号标注、门槛之下的不要、可见性与分级、排除集合；短标题去掉标注，只剩标注时用原标题。
 */
class ContentTitleSimilarityIntegrationTest {
    private static final long AUTHOR = 9_860_001L;
    private static final long BANNED_AUTHOR = 9_860_002L;

    /** 他看过的那一话，标题前挂着老站那样的日期、平台标注 */
    private static final long SEED = 9_860_101L;
    private static final long SEQUEL = 9_860_102L;
    private static final long TEEN_SEQUEL = 9_860_103L;
    private static final long BANNED_SEQUEL = 9_860_104L;
    private static final long UNLISTED_SIDE_STORY = 9_860_105L;
    /** 只和种子共用一样的方括号标注，标题本身毫不相干 */
    private static final long SAME_ANNOTATION = 9_860_106L;
    /** 标题只有标注 */
    private static final long ONLY_ANNOTATION = 9_860_107L;

    private JdbcTemplate jdbc;
    private ContentRecommendationQueryService recommendation;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        recommendation = new ContentRecommendationQueryService(
                new JdbcContentRecommendationReader(new NamedParameterJdbcTemplate(dataSource), FeedTestClock.INSTANCE,
                ContentPolicyTestFixture.allowingReads()));
        cleanup();
        author(AUTHOR, 1);
        author(BANNED_AUTHOR, 0);
        article(SEED, AUTHOR, "【25.12.31/熟/双端/视觉小说】潮汐回响之歌 第一话", "GENERAL", "PUBLIC");
        article(SEQUEL, AUTHOR, "【26.01.15/生/PC】潮汐回响之歌 第二话", "GENERAL", "PUBLIC");
        article(TEEN_SEQUEL, AUTHOR, "潮汐回响之歌 第三话", "TEEN", "PUBLIC");
        article(BANNED_SEQUEL, BANNED_AUTHOR, "潮汐回响之歌 第四话", "GENERAL", "PUBLIC");
        article(UNLISTED_SIDE_STORY, AUTHOR, "潮汐回响之歌 番外", "GENERAL", "UNLISTED");
        article(SAME_ANNOTATION, AUTHOR, "【25.12.31/熟/双端/视觉小说】雪原上的邮差", "GENERAL", "PUBLIC");
        article(ONLY_ANNOTATION, AUTHOR, "【合集】", "GENERAL", "PUBLIC");
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void findsTheSameSeriesButNotWorksThatOnlyShareTheBracketedAnnotation() {
        List<TitleMatch> matches = recommendation.similarTitles(List.of(SEED), ContentRating.GENERAL, List.of(), 10);

        // 封禁作者的、不公开列出的、超出分级的都不在；只共用「【25.12.31/熟/双端/视觉小说】」的那部也不在
        assertThat(matches).extracting(TitleMatch::articleId).containsExactly(SEQUEL);
        assertThat(matches.getFirst().seedArticleId()).isEqualTo(SEED);
        assertThat(matches.getFirst().similarity()).isBetween(0.4, 1.0);
    }

    @Test
    void theViewersRatingAndTheExclusionsStillApply() {
        assertThat(recommendation.similarTitles(List.of(SEED), ContentRating.TEEN, List.of(), 10))
                .extracting(TitleMatch::articleId).containsExactlyInAnyOrder(SEQUEL, TEEN_SEQUEL);
        assertThat(recommendation.similarTitles(List.of(SEED), ContentRating.TEEN, List.of(SEQUEL), 10))
                .extracting(TitleMatch::articleId).containsExactly(TEEN_SEQUEL);
        assertThat(recommendation.similarTitles(List.of(SEED), ContentRating.TEEN, List.of(), 1)).hasSize(1);
        assertThat(recommendation.similarTitles(List.of(), ContentRating.TEEN, List.of(), 10)).isEmpty();
    }

    @Test
    void bareTitlesDropTheAnnotationAndCoverWhatTheViewerCanOpen() {
        var titles = recommendation.bareTitles(
                List.of(SEED, UNLISTED_SIDE_STORY, ONLY_ANNOTATION, TEEN_SEQUEL, BANNED_SEQUEL), ContentRating.GENERAL);

        // 拿着链接能打开的都算（不公开列出的也行）；超出分级、封禁作者的没有；只剩标注的用原标题
        assertThat(titles).containsOnlyKeys(SEED, UNLISTED_SIDE_STORY, ONLY_ANNOTATION);
        assertThat(titles.get(SEED)).isEqualTo("潮汐回响之歌 第一话");
        assertThat(titles.get(UNLISTED_SIDE_STORY)).isEqualTo("潮汐回响之歌 番外");
        assertThat(titles.get(ONLY_ANNOTATION)).isEqualTo("【合集】");
    }

    private void author(long id, int status) {
        jdbc.update("""
                INSERT INTO identity.user_account (id, username, nickname, password, status, role,
                                                   created_at, updated_at, version, token_version)
                VALUES (?, ?, 'Title', 'integration-test', ?, 'USER', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, id, "title-similarity-" + id, status);
    }

    private void article(long id, long author, String title, String rating, String visibility) {
        jdbc.update("""
                INSERT INTO content.article (id, author_id, article_type, status, visibility, title, summary, body_html,
                                             content_rating, published_at)
                VALUES (?, ?, 'GAME', 'PUBLISHED', ?, ?, '', '', ?, CURRENT_TIMESTAMP)
                """, id, author, visibility, title, rating);
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.article WHERE author_id IN (?, ?)", AUTHOR, BANNED_AUTHOR);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?)", AUTHOR, BANNED_AUTHOR);
    }
}
