package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.ContentPolicyTestFixture;

import com.eypasoft.euframe.common.model.TimelineBound;
import com.eypasoft.euframe.content.application.port.out.ContentFeedReader;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.application.query.ContentCreatorView;
import com.eypasoft.euframe.content.application.query.ContentFeedQueryService;
import com.eypasoft.euframe.content.application.query.ContentFeedView;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 关注动态的作品一侧（逐作者 LATERAL 归并 + keyset 上界）与推荐关注的创作者热度榜。
 * 谓词和排序全在 SQL 里，只能用真库测。
 */
class ContentAuthorTimelineIntegrationTest {
    private static final long ALICE = 9_710_001L;
    private static final long BOB = 9_710_002L;
    private static final long CAROL = 9_710_003L;
    private static final long DAVE = 9_710_004L;
    private static final List<Long> AUTHORS = List.of(ALICE, BOB, CAROL, DAVE);
    private static final Instant T = Instant.parse("2026-08-01T10:00:00.123456Z");

    private JdbcTemplate jdbc;
    private ContentFeedQueryService feed;
    private JdbcCreatorRankingReader ranking;
    private long nextArticleId = 9_720_001L;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        var named = new NamedParameterJdbcTemplate(dataSource);
        feed = new ContentFeedQueryService(
                new JdbcContentFeedReader(named, FeedTestClock.INSTANCE,
                ContentPolicyTestFixture.allowingReads()),
                new JdbcMediaAssetReader(named, new ObjectMapper()),
                com.eypasoft.euframe.content.application.port.out.PreviewMediaDelivery.of(asset -> new MediaDeliveryPort.AccessGrant("https://cdn.example/" + asset.storageKey(), T)),
                new JdbcTaxonomyCatalogAdapter(named),
                Optional.empty(), FeedTestClock.INSTANCE);
        ranking = new JdbcCreatorRankingReader(named);
        cleanup();
        AUTHORS.forEach(this::seedUser);
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void listsOnlyTheGivenAuthorsPublicPublishedArticlesNewestFirst() {
        long alice = article(ALICE, "PUBLISHED", "PUBLIC", "GENERAL", T.plusSeconds(3));
        long bob = article(BOB, "PUBLISHED", "PUBLIC", "TEEN", T.plusSeconds(2));
        article(CAROL, "PUBLISHED", "PUBLIC", "GENERAL", T.plusSeconds(4));   // 没关注
        article(ALICE, "PUBLISHED", "PRIVATE", "GENERAL", T.plusSeconds(5));  // 私密
        article(ALICE, "DRAFT", "PUBLIC", "GENERAL", null);                   // 未发布
        long deleted = article(ALICE, "PUBLISHED", "PUBLIC", "GENERAL", T.plusSeconds(6));
        jdbc.update("UPDATE content.article SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?", deleted);
        long adult = article(ALICE, "PUBLISHED", "PUBLIC", "ADULT", T.plusSeconds(7));

        assertThat(ids(feed.listPublishedBy(List.of(ALICE, BOB), null, 10, ContentRating.TEEN)))
                .containsExactly(alice, bob);
        assertThat(ids(feed.listPublishedBy(List.of(ALICE, BOB), null, 10, ContentRating.ADULT)))
                .containsExactly(adult, alice, bob);
        // 分级上限缺失按最严处理
        assertThat(ids(feed.listPublishedBy(List.of(ALICE, BOB), null, 10, null))).containsExactly(alice);
        assertThat(feed.listPublishedBy(List.of(), null, 10, ContentRating.ADULT)).isEmpty();
    }

    @Test
    void keysetBoundsAreExactAtEqualTimestamps() {
        long older = article(ALICE, "PUBLISHED", "PUBLIC", "GENERAL", T.minusSeconds(1));
        long first = article(ALICE, "PUBLISHED", "PUBLIC", "GENERAL", T);
        long second = article(BOB, "PUBLISHED", "PUBLIC", "GENERAL", T);
        long third = article(ALICE, "PUBLISHED", "PUBLIC", "GENERAL", T);
        List<Long> followed = List.of(ALICE, BOB);

        assertThat(ids(feed.listPublishedBy(followed, null, 10, ContentRating.GENERAL)))
                .containsExactly(third, second, first, older);
        assertThat(ids(feed.listPublishedBy(followed, TimelineBound.after(T, second), 10, ContentRating.GENERAL)))
                .containsExactly(first, older);
        assertThat(ids(feed.listPublishedBy(followed, TimelineBound.atOrBefore(T), 10, ContentRating.GENERAL)))
                .containsExactly(third, second, first, older);
        assertThat(ids(feed.listPublishedBy(followed, TimelineBound.before(T), 10, ContentRating.GENERAL)))
                .containsExactly(older);
        assertThat(ids(feed.listPublishedBy(followed, null, 2, ContentRating.GENERAL)))
                .containsExactly(third, second);
        assertThat(feed.listPublishedBy(followed, null, 1, ContentRating.GENERAL).getFirst().publishedAt())
                .isEqualTo(T);
    }

    @Test
    void authorFilteringOnlyMakesSenseInPublicationOrder() {
        assertThatThrownBy(() -> new ContentFeedReader.FeedRequest(null, ContentFeedReader.FeedSort.TRENDING, null, 10,
                ContentRating.GENERAL, List.of(), List.of(ALICE))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void ranksCreatorsByDecayedEngagementWithinTheLastYearAndTheViewersRating() {
        // Alice：近期，互动适中；Bob：半年多前，播放量高得多——90 天折半后仍然领先
        stats(article(ALICE, "PUBLISHED", "PUBLIC", "GENERAL", daysAgo(10)), 100, 10);
        stats(article(ALICE, "PUBLISHED", "PUBLIC", "GENERAL", daysAgo(20)), 50, 0);
        stats(article(BOB, "PUBLISHED", "PUBLIC", "GENERAL", daysAgo(200)), 2000, 0);
        // Carol 的作品超出一年窗口，再火也不计；Dave 只有成人向作品
        stats(article(CAROL, "PUBLISHED", "PUBLIC", "GENERAL", daysAgo(400)), 1_000_000, 0);
        stats(article(DAVE, "PUBLISHED", "PUBLIC", "ADULT", daysAgo(1)), 5000, 0);

        List<ContentCreatorView> teen = mine(ranking.topCreators(100, ContentRating.TEEN));
        assertThat(teen).extracting(ContentCreatorView::authorId).containsExactly(BOB, ALICE);
        assertThat(teen.get(1)).isEqualTo(new ContentCreatorView(ALICE, 2, 150, 10));

        assertThat(mine(ranking.topCreators(100, ContentRating.ADULT)))
                .extracting(ContentCreatorView::authorId).containsExactly(DAVE, BOB, ALICE);
    }

    private List<ContentCreatorView> mine(List<ContentCreatorView> ranked) {
        // 热度榜是全站统计：同一个库里别的测试留下的数据不该影响这里的断言
        Set<Long> seeded = Set.copyOf(AUTHORS);
        return ranked.stream().filter(creator -> seeded.contains(creator.authorId())).toList();
    }

    private static List<Long> ids(List<ContentFeedView.Item> items) {
        return items.stream().map(item -> Long.parseLong(item.id())).toList();
    }

    private static Instant daysAgo(int days) {
        return Instant.now().minusSeconds(days * 86_400L);
    }

    private long article(long authorId, String status, String visibility, String rating, Instant publishedAt) {
        long id = nextArticleId++;
        jdbc.update("""
                INSERT INTO content.article (
                    id, author_id, article_type, status, visibility, content_rating, title, summary, body_html, published_at
                ) VALUES (?, ?, 'VIDEO', ?, ?, ?, ?, '', '', ?)
                """, id, authorId, status, visibility, rating, "作品" + id,
                publishedAt == null ? null : Timestamp.from(publishedAt));
        jdbc.update("INSERT INTO content.video_article (article_id) VALUES (?)", id);
        return id;
    }

    private void stats(long articleId, long views, long likes) {
        jdbc.update("INSERT INTO content.article_stat (article_id, view_count, like_count) VALUES (?, ?, ?)",
                articleId, views, likes);
    }

    private void seedUser(long id) {
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, username, nickname, password, status, role,
                    created_at, updated_at, version, token_version
                ) VALUES (?, ?, 'Timeline Test', 'integration-test', 1, 'USER',
                          CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, id, "content-timeline-" + id);
    }

    private void cleanup() {
        jdbc.update("DELETE FROM content.article WHERE author_id IN (?, ?, ?, ?)", ALICE, BOB, CAROL, DAVE);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?, ?, ?)", ALICE, BOB, CAROL, DAVE);
    }
}
