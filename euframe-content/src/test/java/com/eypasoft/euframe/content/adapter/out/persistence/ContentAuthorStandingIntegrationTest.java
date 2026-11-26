package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.ContentPolicyTestFixture;

import com.eypasoft.euframe.content.application.query.ContentBodyAccessService;
import com.eypasoft.euframe.content.adapter.out.sanitization.JsoupContentBodyPolicy;
import com.eypasoft.euframe.content.application.query.MediaAssetAccessService;
import com.eypasoft.euframe.content.application.port.out.MediaAssetAccessReader;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.content.application.port.out.ContentSearchReader.SearchRow;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.application.query.ContentCreatorView;
import com.eypasoft.euframe.content.application.query.ContentFeedQueryService;
import com.eypasoft.euframe.content.application.query.ContentFeedView;
import com.eypasoft.euframe.content.application.query.ScoredContent;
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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 封禁账号的作品对别人一律不可见：列表、搜索、推荐召回、创作者榜、主页计数不再列出，
 * 拿着链接也打不开详情、放不了媒体、点不了赞；解封后原样回来。编辑自己作品的读取（findById）不受影响。
 *
 * <p>规则只写在 ContentVisibilitySql 一处，这里逐个走真实 SQL，任何一条查询漏用、拼错都会在这里失败。
 * 封禁还要同事务推进作品详情与列表的缓存版本（V71 触发器），否则缓存里的旧列表要等过期才消失。</p>
 */
class ContentAuthorStandingIntegrationTest {
    private static final long AUTHOR = 9_810_001L;
    private static final long OTHER_AUTHOR = 9_810_002L;
    private static final long COLLECTOR = 9_810_003L;
    private static final long ARTICLE = 9_811_001L;
    private static final long UNLISTED_ARTICLE = 9_811_002L;
    private static final long OTHER_ARTICLE = 9_811_003L;
    private static final long VIDEO_ASSET = 9_812_001L;
    private static final long COLLECTION = 9_813_001L;
    private static final String KEYWORD = "standingprobe";

    private JdbcTemplate jdbc;
    private ContentFeedQueryService feed;
    private JdbcContentSearchReader search;
    private JdbcContentArticleReader articles;
    private JdbcContentRecommendationReader recommendation;
    private JdbcCreatorRankingReader ranking;
    private JdbcContentMetricsReader metrics;
    private JdbcPublicVideoEpisodeAccessQuery episodes;
    private MediaAssetAccessReader media;
    private long episodeId;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        var named = new NamedParameterJdbcTemplate(dataSource);
        feed = new ContentFeedQueryService(
                new JdbcContentFeedReader(named, FeedTestClock.INSTANCE,
                ContentPolicyTestFixture.allowingReads()),
                new JdbcMediaAssetReader(named, new ObjectMapper()),
                com.eypasoft.euframe.content.application.port.out.PreviewMediaDelivery.of(asset -> new MediaDeliveryPort.AccessGrant(
                        "https://cdn.example/" + asset.storageKey(), Instant.parse("2026-09-25T01:00:00Z"))),
                new JdbcTaxonomyCatalogAdapter(named),
                Optional.empty(), FeedTestClock.INSTANCE);
        search = new JdbcContentSearchReader(named,
                ContentPolicyTestFixture.allowingReads());
        articles = new JdbcContentArticleReader(named);
        recommendation = new JdbcContentRecommendationReader(named, FeedTestClock.INSTANCE,
                ContentPolicyTestFixture.allowingReads());
        ranking = new JdbcCreatorRankingReader(named);
        metrics = new JdbcContentMetricsReader(named);
        episodes = new JdbcPublicVideoEpisodeAccessQuery(named,
                ContentPolicyTestFixture.allowingReads());
        media = new MediaAssetAccessService(new JdbcMediaAssetVisibilityReader(named),
                new JsoupContentBodyPolicy(),
                new ContentBodyAccessService(new JsoupContentBodyPolicy(),
                        (article, user) -> false, user -> java.util.Optional.empty()), new JdbcContentDownloadReader(named),
                ContentPolicyTestFixture.allowingReads());
        cleanup();
        seed();
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void listingsLeaveOutTheWorksOfABannedAuthor() {
        ban(AUTHOR);

        assertThat(feedIds()).doesNotContain(ARTICLE).contains(OTHER_ARTICLE);
        assertThat(ids(feed.listVisible(List.of(ARTICLE, OTHER_ARTICLE), ContentRating.GENERAL))).containsExactly(OTHER_ARTICLE);
        assertThat(searchIds()).containsExactly(OTHER_ARTICLE);
        assertThat(search.suggestions(KEYWORD, 20, ContentRating.GENERAL)).containsExactly("Other " + KEYWORD);
        assertThat(search.findByAuthor(AUTHOR, null, new PageWindow(0, 20), ContentRating.GENERAL).totalElements()).isZero();
        assertThat(recommendation.publishedSince(Instant.now().minusSeconds(86_400), ContentRating.GENERAL, 500))
                .extracting(ScoredContent::articleId).doesNotContain(ARTICLE).contains(OTHER_ARTICLE);
        assertThat(ranking.topCreators(500, ContentRating.GENERAL))
                .extracting(ContentCreatorView::authorId).doesNotContain(AUTHOR).contains(OTHER_AUTHOR);
        // 主页上的作品数与作品栏目对得上：一部都列不出来，就一部都不算
        assertThat(metrics.getUserMetrics(AUTHOR).videoCount()).isZero();
    }

    @Test
    void linksToABannedAuthorsWorkStopOpeningButTheOwnerStillReadsItForEditing() {
        ban(AUTHOR);

        assertThat(articles.findPublishedSnapshot(ARTICLE)).isEmpty();
        assertThat(articles.findPublishedSnapshot(UNLISTED_ARTICLE)).isEmpty();
        assertThat(articles.findById(ARTICLE)).isPresent();
        assertThat(episodes.isPubliclyAccessible(episodeId, ContentRating.ADULT)).isFalse();
        assertThat(media.isReadableAt(VIDEO_ASSET, ContentRating.ADULT)).isFalse();
        assertThat(favoriteIds(COLLECTOR)).containsExactly(OTHER_ARTICLE);
        // 别人的作品不受牵连
        assertThat(articles.findPublishedSnapshot(OTHER_ARTICLE)).isPresent();
    }

    @Test
    void unbanningBringsEverythingBack() {
        ban(AUTHOR);
        jdbc.update("UPDATE identity.user_account SET status = 1 WHERE id = ?", AUTHOR);

        assertThat(feedIds()).contains(ARTICLE);
        assertThat(searchIds()).containsExactlyInAnyOrder(ARTICLE, OTHER_ARTICLE);
        assertThat(search.findByAuthor(AUTHOR, null, new PageWindow(0, 20), ContentRating.GENERAL).totalElements()).isEqualTo(1);
        assertThat(metrics.getUserMetrics(AUTHOR).videoCount()).isEqualTo(1);
        assertThat(articles.findPublishedSnapshot(ARTICLE)).isPresent();
        assertThat(articles.findPublishedSnapshot(UNLISTED_ARTICLE)).isPresent();
        assertThat(episodes.isPubliclyAccessible(episodeId, ContentRating.ADULT)).isTrue();
        assertThat(media.isReadableAt(VIDEO_ASSET, ContentRating.ADULT)).isTrue();
    }

    /** 不公开列出的作品只有收藏夹主人自己在收藏里看得到：他收藏时拿着链接，别人没有。 */
    @Test
    void anUnlistedFavoriteShowsOnlyToTheCollectionOwner() {
        assertThat(favoriteIds(COLLECTOR)).containsExactlyInAnyOrder(ARTICLE, UNLISTED_ARTICLE, OTHER_ARTICLE);
        assertThat(favoriteIds(OTHER_AUTHOR)).containsExactlyInAnyOrder(ARTICLE, OTHER_ARTICLE);
    }

    @Test
    void privateCollectionsHideTheirItemsFromVisitorsUntilTheOwnerPublishesThem() {
        jdbc.update("UPDATE collection.user_collection SET visibility = 'PRIVATE' WHERE id = ?", COLLECTION);
        assertThat(favoriteIds(OTHER_AUTHOR)).isEmpty();
        assertThat(search.findFavorites(COLLECTOR, null, new PageWindow(0, 20), ContentRating.GENERAL).totalElements()).isZero();
        assertThat(favoriteIds(COLLECTOR)).containsExactlyInAnyOrder(ARTICLE, UNLISTED_ARTICLE, OTHER_ARTICLE);
        jdbc.update("UPDATE collection.user_collection SET visibility = 'PUBLIC' WHERE id = ?", COLLECTION);
        assertThat(favoriteIds(OTHER_AUTHOR)).containsExactlyInAnyOrder(ARTICLE, OTHER_ARTICLE);
        jdbc.update("UPDATE content.article SET content_rating = 'ADULT' WHERE id = ?", OTHER_ARTICLE);
        assertThat(favoriteIds(OTHER_AUTHOR)).containsExactly(ARTICLE);
    }

    @Test
    void banningAdvancesTheArticleAndFeedCacheRevisionsInTheSameTransaction() {
        long article = revision("content-article");
        long feedRevision = revision("content-feed");

        ban(AUTHOR);

        assertThat(revision("content-article")).isGreaterThan(article);
        assertThat(revision("content-feed")).isGreaterThan(feedRevision);
    }

    private List<Long> feedIds() {
        return ids(feed.getFeed(null, "latest", null, 50, ContentRating.GENERAL, null, null).items());
    }

    private List<Long> searchIds() {
        return search.search(KEYWORD, null, new PageWindow(0, 20), false, ContentRating.GENERAL).content().stream()
                .map(SearchRow::id).toList();
    }

    private List<Long> favoriteIds(long viewerId) {
        return search.findFavorites(COLLECTOR, viewerId, new PageWindow(0, 20), ContentRating.GENERAL).content().stream()
                .map(SearchRow::id).toList();
    }

    private static List<Long> ids(List<ContentFeedView.Item> items) {
        return items.stream().map(item -> Long.parseLong(item.id())).toList();
    }

    private long revision(String cacheName) {
        Long revision = jdbc.queryForObject("SELECT revision FROM system.cache_revision WHERE cache_name = ?", Long.class, cacheName);
        return revision == null ? 0 : revision;
    }

    private void ban(long userId) {
        jdbc.update("UPDATE identity.user_account SET status = 0 WHERE id = ?", userId);
    }

    private void seed() {
        seedUser(AUTHOR);
        seedUser(OTHER_AUTHOR);
        seedUser(COLLECTOR);
        Instant now = Instant.now();
        video(ARTICLE, AUTHOR, "PUBLIC", "Banned " + KEYWORD, now.minusSeconds(60));
        video(UNLISTED_ARTICLE, AUTHOR, "UNLISTED", "Unlisted " + KEYWORD, now.minusSeconds(120));
        video(OTHER_ARTICLE, OTHER_AUTHOR, "PUBLIC", "Other " + KEYWORD, now.minusSeconds(180));
        jdbc.update("""
                INSERT INTO content.media_asset (
                    id, owner_id, storage_location_code, bucket_name, storage_key, media_kind,
                    mime_type, byte_size, sha256, status
                ) VALUES (?, ?, 'local', '', 'standing/video.mp4', 'VIDEO', 'video/mp4', 10, ?, 'READY')
                """, VIDEO_ASSET, AUTHOR, "a".repeat(64));
        episodeId = jdbc.queryForObject("""
                INSERT INTO content.video_episode (article_id, title, position, video_asset_id, duration_ms)
                VALUES (?, 'Episode', 0, ?, 1000)
                RETURNING id
                """, Long.class, ARTICLE, VIDEO_ASSET);
        jdbc.update("""
                INSERT INTO collection.user_collection (id, owner_id, name, visibility)
                VALUES (?, ?, 'Standing probe', 'PUBLIC')
                """, COLLECTION, COLLECTOR);
        for (long article : List.of(ARTICLE, UNLISTED_ARTICLE, OTHER_ARTICLE)) {
            jdbc.update("""
                    INSERT INTO collection.collection_article (collection_id, article_id, added_by)
                    VALUES (?, ?, ?)
                    """, COLLECTION, article, COLLECTOR);
        }
    }

    private void video(long id, long authorId, String visibility, String title, Instant publishedAt) {
        jdbc.update("""
                INSERT INTO content.article (
                    id, author_id, article_type, status, visibility, title, summary, body_html, published_at
                ) VALUES (?, ?, 'VIDEO', 'PUBLISHED', ?, ?, '', '', ?)
                """, id, authorId, visibility, title, Timestamp.from(publishedAt));
        jdbc.update("INSERT INTO content.video_article (article_id) VALUES (?)", id);
        jdbc.update("INSERT INTO content.article_stat (article_id, view_count, like_count) VALUES (?, 10, 1)", id);
    }

    private void seedUser(long id) {
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, username, nickname, password, status, role,
                    created_at, updated_at, version, token_version
                ) VALUES (?, ?, 'Standing Test', 'integration-test', 1, 'USER',
                          CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, id, "content-standing-" + id);
    }

    private void cleanup() {
        jdbc.update("DELETE FROM collection.collection_article WHERE collection_id = ?", COLLECTION);
        jdbc.update("DELETE FROM collection.user_collection WHERE id = ?", COLLECTION);
        jdbc.update("DELETE FROM content.article WHERE id IN (?, ?, ?)", ARTICLE, UNLISTED_ARTICLE, OTHER_ARTICLE);
        jdbc.update("DELETE FROM content.media_asset WHERE id = ?", VIDEO_ASSET);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?, ?)", AUTHOR, OTHER_AUTHOR, COLLECTOR);
    }
}
