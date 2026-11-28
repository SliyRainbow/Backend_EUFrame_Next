package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.model.PageWindow;

import com.eypasoft.euframe.content.application.port.out.ContentFeedReader;

import com.eypasoft.euframe.content.domain.model.ArticleType;

import java.util.List;

import org.mockito.Mockito;

import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;

import com.eypasoft.euframe.content.application.query.ContentAccessPolicy;

import com.eypasoft.euframe.content.ContentPolicyTestFixture;

import com.eypasoft.euframe.content.application.query.ContentFeedQueryService;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.content.application.query.ContentFeedView;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JdbcContentFeedIntegrationTest {
    private static final long TEST_USER_ID = 9_500_001L;
    private static final long VIDEO_ARTICLE_ID = 9_600_001L;
    private static final long MUSIC_ARTICLE_ID = 9_600_002L;
    private static final long UNLISTED_ARTICLE_ID = 9_600_003L;
    private static final long LITERATURE_ARTICLE_ID = 9_600_004L;
    private static final long GALLERY_ARTICLE_ID = 9_600_005L;
    private static final long GAME_ARTICLE_ID = 9_600_006L;
    private static final long VIDEO_ASSET_ID = 9_610_001L;
    private static final long VIDEO_COVER_ID = 9_610_002L;
    private static final long AUDIO_ASSET_ID = 9_610_003L;
    private static final long MUSIC_COVER_ID = 9_610_004L;
    private static final long GALLERY_IMAGE_ID = 9_610_005L;
    private static final long GALLERY_THUMBNAIL_ID = 9_610_006L;
    private static final long GAME_PACKAGE_ASSET_ID = 9_610_007L;
    private static final long TAXO_DIM_ID = 9_620_001L;
    private static final long TAXO_TERM_A = 9_620_002L;
    private static final long TAXO_TERM_B = 9_620_003L;

    private JdbcTemplate jdbc;
    private ContentFeedQueryService service;
    private com.eypasoft.euframe.content.application.query.ContentSearchQueryService search;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        NamedParameterJdbcTemplate named = new NamedParameterJdbcTemplate(dataSource);
        service = new ContentFeedQueryService(
                new JdbcContentFeedReader(named, FeedTestClock.INSTANCE,
                ContentPolicyTestFixture.allowingReads()),
                new JdbcMediaAssetReader(named, new ObjectMapper()),
                com.eypasoft.euframe.content.application.port.out.PreviewMediaDelivery.of(asset ->
                        new com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort.AccessGrant(
                        "https://cdn.example/" + asset.storageKey(), java.time.Instant.parse("2026-07-19T01:00:00Z"))),
                new JdbcTaxonomyCatalogAdapter(named),
                Optional.empty(), FeedTestClock.INSTANCE
        );
        cleanup();
        seedUser();
        seedAssets();
        seedArticles();
        search = new com.eypasoft.euframe.content.application.query.ContentSearchQueryService(
                new JdbcContentSearchReader(named,
                ContentPolicyTestFixture.allowingReads()), new JdbcMediaAssetReader(named, new ObjectMapper()),
                com.eypasoft.euframe.content.application.port.out.PreviewMediaDelivery.of(asset ->
                        new com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort.AccessGrant(
                                "https://cdn.example/" + asset.storageKey(), java.time.Instant.parse("2026-07-19T01:00:00Z"))),
                Optional.empty());
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void rejectsRetiredCursorVersionsAndContentTypeAliases() {
        String oldCursor = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
                "2|VIDEO|none|1784419200000|9600001".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        org.junit.jupiter.api.Assertions.assertThrows(com.eypasoft.euframe.common.exception.BusinessException.class,
                () -> service.getFeed("VIDEO", "latest", oldCursor, 20, ContentRating.GENERAL, null, null));
        for (String alias : List.of("ARTICLE", "ARTICLES", "GALLERIES", "IMAGES", "GAMES")) {
            org.junit.jupiter.api.Assertions.assertThrows(com.eypasoft.euframe.common.exception.BusinessException.class,
                    () -> service.getFeed(alias, "latest", null, 20, ContentRating.GENERAL, null, null));
        }
    }

    @Test
    void disabledChannelsAreFilteredBeforeLimitsAndSearchCounts() {
        var settings = Mockito.mock(RuntimeSettingsProvider.class);
        Mockito.when(settings.featureModules()).thenReturn(
                new RuntimeSettingsProvider.FeatureModules(
                        false, true, true, true, true, true, true, true));
        var policy = new ContentAccessPolicy(settings, null, null, null);
        var named = new NamedParameterJdbcTemplate(jdbc.getDataSource());
        var filtered = new JdbcContentFeedReader(named, FeedTestClock.INSTANCE, policy);
        jdbc.update("UPDATE content.article SET published_at = now() + interval '1 day' WHERE id = ?", VIDEO_ARTICLE_ID);
        var page = filtered.read(new ContentFeedReader.FeedRequest(
                null, ContentFeedReader.FeedSort.LATEST,
                null, 2, ContentRating.ADULT, List.of(), List.of()));
        assertEquals(2, page.size());
        assertTrue(page.stream().noneMatch(item -> item.type() == ArticleType.VIDEO));
        var catalog = new JdbcContentSearchReader(named, policy);
        var result = catalog.search("", null, new PageWindow(0, 1), false, ContentRating.ADULT);
        assertEquals(jdbc.queryForObject("SELECT count(*) FROM content.article WHERE status='PUBLISHED'"
                + " AND visibility='PUBLIC' AND deleted_at IS NULL AND article_type <> 'VIDEO'", Long.class), result.totalElements());
        assertEquals(1, result.content().size());
        assertTrue(result.content().getFirst().type() != ArticleType.VIDEO);
    }

    @Test
    void readsTypedPreviewsAndUsesStableKeysetCursors() {
        ContentFeedView.Page first = service.getFeed(null, "latest", null, 1, ContentRating.GENERAL, null, null);
        assertEquals(Long.toString(MUSIC_ARTICLE_ID), first.items().getFirst().id());
        assertTrue(first.hasMore());
        assertNotNull(first.nextCursor());
        assertEquals("https://cdn.example/covers/music.jpg", first.items().getFirst().cover().url());
        assertInstanceOf(ContentFeedView.MusicPreview.class, first.items().getFirst().preview());

        ContentFeedView.Page second = service.getFeed(null, "latest", first.nextCursor(), 1, ContentRating.GENERAL, null, null);
        assertEquals(Long.toString(VIDEO_ARTICLE_ID), second.items().getFirst().id());
        assertTrue(second.hasMore());
        assertInstanceOf(ContentFeedView.VideoPreview.class, second.items().getFirst().preview());

        // 逐页走到末尾：游标必须能穷尽全部公开文章，且最后一页 hasMore=false。
        // 种子里有 5 篇公开文章（UNLISTED 那篇不算），按 published_at 倒序依次翻。
        String cursor = second.nextCursor();
        int visited = 2;
        while (cursor != null) {
            ContentFeedView.Page page = service.getFeed(null, "latest", cursor, 1, ContentRating.GENERAL, null, null);
            assertEquals(1, page.items().size());
            visited++;
            cursor = page.hasMore() ? page.nextCursor() : null;
            if (!page.hasMore()) assertNull(page.nextCursor());
        }
        assertEquals(5, visited);

        ContentFeedView.Page videoOnly = service.getFeed("video", "trending", null, 20, ContentRating.GENERAL, null, null);
        assertEquals(1, videoOnly.items().size());
        assertEquals(Long.toString(VIDEO_ARTICLE_ID), videoOnly.items().getFirst().id());
    }

    @Test
    void tagBrowsingUsesExactCanonicalNamesAndKeepsVisibilityRatingAndPagination() {
        long canonical = 9_630_001L, alias = 9_630_002L, other = 9_630_003L;
        try {
            jdbc.update("""
                    INSERT INTO content.tag(id,name,normalized_name)
                    VALUES (?, 'Tag & One','tag & one'),(?, 'Alias','alias'),(?, 'Tag & One More','tag & one more')
                    """,
                    canonical, alias, other);
            jdbc.update("INSERT INTO content.tag_alias(tag_id,canonical_tag_id) VALUES (?,?)", alias, canonical);
            for (long article : new long[]{VIDEO_ARTICLE_ID, MUSIC_ARTICLE_ID, UNLISTED_ARTICLE_ID, GAME_ARTICLE_ID}) {
                jdbc.update("INSERT INTO content.article_tag(article_id,tag_id,position) VALUES (?,?,0)", article, canonical);
            }
            jdbc.update("INSERT INTO content.article_tag(article_id,tag_id,position) VALUES (?,?,0)", GALLERY_ARTICLE_ID, other);
            jdbc.update("UPDATE content.article SET content_rating='ADULT' WHERE id=?", GAME_ARTICLE_ID);
            var first = search.byTag(" TAG & ONE ", "", null, 1, 1, ContentRating.GENERAL);
            assertEquals(2, first.totalElements());
            assertEquals(MUSIC_ARTICLE_ID, first.content().getFirst().id());
            assertEquals(VIDEO_ARTICLE_ID, search.byTag("alias", "", null, 2, 1, ContentRating.GENERAL).content().getFirst().id());
            assertEquals(1, search.byTag("alias", "Video", null, 1, 20, ContentRating.GENERAL).totalElements());
            assertEquals(1, search.byTag("alias", "", ArticleType.VIDEO,
                    1, 20, ContentRating.GENERAL).totalElements());
            assertEquals(3, search.byTag("tag & one", "", null, 1, 20, ContentRating.ADULT).totalElements());
            assertEquals(0, search.byTag("tag &", "", null, 1, 20, ContentRating.ADULT).totalElements());
            assertEquals(0, search.byTag("' OR 1=1 --", "", null, 1, 20, ContentRating.ADULT).totalElements());
            jdbc.update("UPDATE content.article SET visibility='PRIVATE' WHERE id=?", VIDEO_ARTICLE_ID);
            assertEquals(1, search.byTag("alias", "", null, 1, 20, ContentRating.GENERAL).totalElements());
            jdbc.update("UPDATE content.article SET status='DRAFT' WHERE id=?", MUSIC_ARTICLE_ID);
            assertEquals(0, search.byTag("alias", "", null, 1, 20, ContentRating.GENERAL).totalElements());
        } finally {
            jdbc.update("DELETE FROM content.article_tag WHERE tag_id IN (?,?,?)", canonical, alias, other);
            jdbc.update("DELETE FROM content.tag_alias WHERE tag_id=?", alias);
            jdbc.update("DELETE FROM content.tag WHERE id IN (?,?,?)", canonical, alias, other);
        }
    }

    /**
     * feed 的 SQL 按 article_type 裁剪 join（8-join 规划 29ms → 2-join 13ms），
     * 于是每种类型都有一条**独立拼出来的** SQL。任一变体拼错（列名笔误、join 漏掉）
     * 都只会在运行期抛 SQLException，编译期发现不了。
     *
     * <p>这个测试逐个跑真实 SQL，是那次裁剪的安全网。新增内容类型时，
     * 这里必须同步补一行——否则新类型的 feed 是完全未验证的。</p>
     */
    @Test
    void servesEveryTypeScopedFeedVariantAndTheMixedVariant() {
        assertTypedFeed("video", VIDEO_ARTICLE_ID, ContentFeedView.VideoPreview.class);
        assertTypedFeed("music", MUSIC_ARTICLE_ID, ContentFeedView.MusicPreview.class);
        assertTypedFeed("literature", LITERATURE_ARTICLE_ID, ContentFeedView.LiteraturePreview.class);
        assertTypedFeed("gallery", GALLERY_ARTICLE_ID, ContentFeedView.GalleryPreview.class);
        assertTypedFeed("game", GAME_ARTICLE_ID, ContentFeedView.GamePreview.class);

        // 混合 feed（首页）无法裁剪，仍走全量 join 形态；五条公开文章都要出现。
        ContentFeedView.Page mixed = service.getFeed(null, "latest", null, 20, ContentRating.GENERAL, null, null);
        assertEquals(5, mixed.items().size());
        assertEquals(5, mixed.items().stream().map(ContentFeedView.Item::preview).distinct().count());
    }

    /** 每种类型的预览数据都必须来自它自己的扩展表/子表，而不是恰好为 null。 */
    @Test
    void carriesTypeSpecificPreviewPayloadAfterJoinPruning() {
        var literature = (ContentFeedView.LiteraturePreview) onlyItem("literature").preview();
        assertEquals(4200, literature.wordCount());
        assertEquals(21, literature.readingMinutes());

        var gallery = (ContentFeedView.GalleryPreview) onlyItem("gallery").preview();
        assertEquals("GRID", gallery.layoutStyle());
        // 封面回退：文章没设 cover_asset_id，应回退到首图的缩略图
        assertEquals("https://cdn.example/gallery/page-1-thumb.png", onlyItem("gallery").cover().url());

        var game = (ContentFeedView.GamePreview) onlyItem("game").preview();
        assertEquals("Ren'Py", game.engine());

        var video = (ContentFeedView.VideoPreview) onlyItem("video").preview();
        assertEquals(125_000L, video.durationMs());

        var music = (ContentFeedView.MusicPreview) onlyItem("music").preview();
        assertEquals("Track artist", music.artist());
        assertEquals("Album", music.album());
        assertEquals(185_000L, music.durationMs());
    }

    @Test
    void suggestionsRoundTripThroughAllFiveOverviewGroupsAndReuseCategoryPreviews() {
        jdbc.update("UPDATE content.article SET title = 'Search fixture ' || title WHERE author_id = ?", TEST_USER_ID);
        var overview = search.overview("Search fixture", 8, ContentRating.GENERAL);
        assertEquals(5, overview.size());
        var suggestions = search.suggestions("Search fixture", 20, ContentRating.GENERAL);
        assertEquals(5, suggestions.size());
        for (String title : suggestions) {
            assertTrue(search.overview(title, 8, ContentRating.GENERAL).values().stream().anyMatch(page -> !page.content().isEmpty()));
        }
        for (var type : ArticleType.values()) {
            var category = onlyItem(type.name().toLowerCase(java.util.Locale.ROOT));
            var result = search.search(category.title(), type, 1, 20, false, ContentRating.GENERAL).content().getFirst();
            assertEquals(category.preview(), result.preview());
            assertEquals(category.cover() == null ? null : category.cover().url(), result.coverUrl());
            assertEquals(category.cover() == null ? null : category.cover().width(), result.coverWidth());
            assertEquals(category.cover() == null ? null : category.cover().height(), result.coverHeight());
            assertEquals(category.publishedAt(), result.publishedAt());
        }
    }

    @Test
    void literalSuggestedGameTitlesAndRatingRevocationUseTheSameSearchBoundary() {
        String title = "【23.10.2/SL/模型生成器】Open Pony & 100%_搜索 " + "长标题".repeat(40);
        jdbc.update("UPDATE content.article SET title = ? WHERE id = ?", title, GAME_ARTICLE_ID);
        assertTrue(search.suggestions("模型生成器", 8, ContentRating.GENERAL).contains(title));
        assertEquals(GAME_ARTICLE_ID, search.overview(title, 8, ContentRating.GENERAL)
                .get(ArticleType.GAME).content().getFirst().id());
        jdbc.update("UPDATE content.article SET content_rating = 'ADULT' WHERE id = ?", GAME_ARTICLE_ID);
        assertTrue(search.suggestions("模型生成器", 8, ContentRating.GENERAL).isEmpty());
        assertTrue(search.overview(title, 8, ContentRating.GENERAL)
                .get(ArticleType.GAME).content().isEmpty());
    }

    @Test
    void mixedSearchPagesAllArticleTypesInOneStableOrderAndRetainsVisibilityRules() {
        jdbc.update("UPDATE content.article SET title = 'Mixed search ' || title WHERE author_id = ?", TEST_USER_ID);
        // Tied dates must still have a stable id order across page boundaries.
        jdbc.update("UPDATE content.article SET published_at = '2026-07-18T00:00:00Z' WHERE id = ?", MUSIC_ARTICLE_ID);
        var expected = java.util.List.of(MUSIC_ARTICLE_ID, VIDEO_ARTICLE_ID, GAME_ARTICLE_ID, GALLERY_ARTICLE_ID, LITERATURE_ARTICLE_ID);
        var visited = new java.util.ArrayList<Long>();
        for (int pageNumber = 1; pageNumber <= 3; pageNumber++) {
            var page = search.search("Mixed search", null, pageNumber, 2, false, ContentRating.GENERAL);
            assertEquals(5, page.totalElements());
            assertEquals(3, page.totalPages());
            page.content().forEach(item -> {
                visited.add(item.id());
                assertNotNull(item.preview());
                assertEquals(onlyItem(item.type().name().toLowerCase(java.util.Locale.ROOT)).preview(), item.preview());
            });
        }
        assertEquals(expected, visited);
        // Popularity ties also need an id tie-breaker before pagination and full previews afterwards.
        jdbc.update("UPDATE content.article_stat SET like_count = 7 WHERE article_id IN (SELECT id FROM content.article WHERE author_id = ?)",
                TEST_USER_ID);
        jdbc.update("UPDATE content.article_stat SET like_count = 9 WHERE article_id = ?", LITERATURE_ARTICLE_ID);
        var popularIds = new java.util.ArrayList<Long>();
        for (int pageNumber = 1; pageNumber <= 3; pageNumber++) {
            var page = search.search("Mixed search", null, pageNumber, 2, true, ContentRating.GENERAL);
            page.content().forEach(item -> {
                popularIds.add(item.id());
                assertEquals(onlyItem(item.type().name().toLowerCase(java.util.Locale.ROOT)).preview(), item.preview());
            });
        }
        var popularExpected = new java.util.ArrayList<Long>();
        popularExpected.add(LITERATURE_ARTICLE_ID);
        expected.stream().filter(id -> id != LITERATURE_ARTICLE_ID).sorted(java.util.Comparator.reverseOrder())
                .forEach(popularExpected::add);
        assertEquals(popularExpected, popularIds);
        assertTrue(search.search("Mixed search", null, 4, 2, true, ContentRating.GENERAL).content().isEmpty());
        jdbc.update("UPDATE content.article SET content_rating = 'ADULT' WHERE id = ?", MUSIC_ARTICLE_ID);
        jdbc.update("UPDATE content.article SET status = 'DRAFT' WHERE id = ?", GAME_ARTICLE_ID);
        var guest = search.search("Mixed search", null, 1, 20, false, ContentRating.GENERAL);
        assertEquals(java.util.List.of(VIDEO_ARTICLE_ID, GALLERY_ARTICLE_ID, LITERATURE_ARTICLE_ID),
                guest.content().stream().map(item -> item.id()).toList());
        assertEquals(3, guest.totalElements());
        var adult = search.search("Mixed search", null, 1, 20, false, ContentRating.ADULT);
        assertEquals(4, adult.totalElements());
        assertEquals(MUSIC_ARTICLE_ID, adult.content().getFirst().id());
    }

    private void assertTypedFeed(String type, long expectedArticleId, Class<?> expectedPreview) {
        ContentFeedView.Page page = service.getFeed(type, "latest", null, 20, ContentRating.GENERAL, null, null);
        assertEquals(1, page.items().size(), () -> type + " feed should return exactly the seeded article");
        assertEquals(Long.toString(expectedArticleId), page.items().getFirst().id());
        assertInstanceOf(expectedPreview, page.items().getFirst().preview());
    }

    private ContentFeedView.Item onlyItem(String type) {
        return service.getFeed(type, "latest", null, 20, ContentRating.GENERAL, null, null).items().getFirst();
    }

    /**
     * 分级门禁（V35）在 feed 的落点：分级条件写死在 WHERE_PUBLIC，六个 SQL 变体
     * （5 类型 + 混合）全部继承，这里对"混合 + 一个类型变体"做穿透验证。
     * 上限语义是"不超过"，不是"等于"——TEEN 上限要能看到 GENERAL。
     */
    @Test
    void ratingCapFiltersEveryFeedVariant() {
        jdbc.update("UPDATE content.article SET content_rating='ADULT' WHERE id=?", VIDEO_ARTICLE_ID);
        jdbc.update("UPDATE content.article SET content_rating='TEEN' WHERE id=?", MUSIC_ARTICLE_ID);

        ContentFeedView.Page guest = service.getFeed(null, "latest", null, 20, ContentRating.GENERAL, null, null);
        assertEquals(3, guest.items().size());
        assertTrue(guest.items().stream().noneMatch(item -> Long.toString(VIDEO_ARTICLE_ID).equals(item.id())));
        assertTrue(guest.items().stream().noneMatch(item -> Long.toString(MUSIC_ARTICLE_ID).equals(item.id())));

        ContentFeedView.Page teen = service.getFeed(null, "latest", null, 20, ContentRating.TEEN, null, null);
        assertEquals(4, teen.items().size());
        assertTrue(teen.items().stream().anyMatch(item -> Long.toString(MUSIC_ARTICLE_ID).equals(item.id())));
        assertTrue(teen.items().stream().noneMatch(item -> Long.toString(VIDEO_ARTICLE_ID).equals(item.id())));

        ContentFeedView.Page adult = service.getFeed(null, "latest", null, 20, ContentRating.ADULT, null, null);
        assertEquals(5, adult.items().size());

        assertEquals(0, service.getFeed("video", "latest", null, 20, ContentRating.GENERAL, null, null).items().size());
        assertEquals(1, service.getFeed("video", "latest", null, 20, ContentRating.ADULT, null, null).items().size());
    }

    /** 缓存键必须把不同分级的查看者分开，否则通行证用户预热的缓存会直接喂给游客。 */
    @Test
    void cacheKeySeparatesViewersByRating() {
        org.junit.jupiter.api.Assertions.assertNotEquals(
                ContentFeedQueryService.cacheKey(null, "latest", 20, ContentRating.GENERAL, null),
                ContentFeedQueryService.cacheKey(null, "latest", 20, ContentRating.ADULT, null));
    }

    @Test
    void discoveryFeedNeverReturnsUnlistedArticles() {
        ContentFeedView.Page page = service.getFeed(null, "latest", null, 20, ContentRating.GENERAL, null, null);

        assertTrue(page.items().stream().noneMatch(item -> Long.toString(UNLISTED_ARTICLE_ID).equals(item.id())));
    }

    @Test
    void filtersFeedBySubcategory() {
        jdbc.update("""
                INSERT INTO content.taxonomy_dimension (id, article_type, dimension_key, name_zh, name_en, selection_mode)
                VALUES (?, 'VIDEO', 'feed-format', '视频形式', 'Format', 'MULTI')
                """, TAXO_DIM_ID);
        jdbc.update("""
                INSERT INTO content.taxonomy_term (id, dimension_id, term_key, name_zh, name_en)
                VALUES (?, ?, 'feed-pmv', 'PMV', 'PMV'), (?, ?, 'feed-mmd', 'MMD', 'MMD')
                """, TAXO_TERM_A, TAXO_DIM_ID, TAXO_TERM_B, TAXO_DIM_ID);
        jdbc.update("""
                INSERT INTO content.article_taxonomy (article_id, article_type, dimension_id, term_id)
                VALUES (?, 'VIDEO', ?, ?)
                """, VIDEO_ARTICLE_ID, TAXO_DIM_ID, TAXO_TERM_A);

        ContentFeedView.Page matched = service.getFeed("video", "latest", null, 20, ContentRating.GENERAL, "feed-pmv", null);
        assertEquals(1, matched.items().size());
        assertEquals(Long.toString(VIDEO_ARTICLE_ID), matched.items().getFirst().id());

        // 未分配该子分类的文章不出现
        assertEquals(0, service.getFeed("video", "latest", null, 20, ContentRating.GENERAL, "feed-mmd", null).items().size());
        // 未知子分类 → 空，而不是退化成不筛选
        assertEquals(0, service.getFeed("video", "latest", null, 20, ContentRating.GENERAL, "does-not-exist", null).items().size());
        // 不带分类时该文章正常出现（回归）
        assertTrue(service.getFeed("video", "latest", null, 20, ContentRating.GENERAL, null, null).items().stream()
                .anyMatch(item -> Long.toString(VIDEO_ARTICLE_ID).equals(item.id())));
    }

    private void seedAssets() {
        insertAsset(VIDEO_ASSET_ID, "video/source.mp4", "VIDEO", "video/mp4", null, null);
        insertAsset(VIDEO_COVER_ID, "covers/video.jpg", "IMAGE", "image/jpeg", 1600, 900);
        insertAsset(AUDIO_ASSET_ID, "music/source.flac", "AUDIO", "audio/flac", null, null);
        insertAsset(MUSIC_COVER_ID, "covers/music.jpg", "IMAGE", "image/jpeg", 1000, 1000);
        insertAsset(GALLERY_IMAGE_ID, "gallery/page-1.png", "IMAGE", "image/png", 1200, 1600);
        insertAsset(GALLERY_THUMBNAIL_ID, "gallery/page-1-thumb.png", "IMAGE", "image/png", 300, 400);
        insertAsset(GAME_PACKAGE_ASSET_ID, "games/build.zip", "ARCHIVE", "application/zip", null, null);
    }

    private void seedUser() {
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, username, nickname, password, status, role,
                    created_at, updated_at, version, token_version
                ) VALUES (?, ?, 'Integration Test', 'integration-test', 1, 'USER',
                          CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, TEST_USER_ID, "content-it-" + TEST_USER_ID);
    }

    private void insertAsset(long id, String key, String kind, String mime, Integer width, Integer height) {
        jdbc.update("""
                INSERT INTO content.media_asset (
                    id, owner_id, storage_location_code, bucket_name, storage_key, media_kind,
                    mime_type, byte_size, sha256, width, height, status
                ) VALUES (?, ?, 'local', '', ?, ?, ?, 10, ?, ?, ?, 'READY')
                """, id, TEST_USER_ID, key, kind, mime,
                Long.toHexString(id).repeat(64).substring(0, 64), width, height);
    }

    private void seedArticles() {
        jdbc.update("""
                INSERT INTO content.article (
                    id, author_id, article_type, status, visibility, title, summary, body_html, published_at
                ) VALUES (?, ?, 'VIDEO', 'PUBLISHED', 'PUBLIC', 'Video feed', 'Video summary', '', '2026-07-18T00:00:00Z')
                """, VIDEO_ARTICLE_ID, TEST_USER_ID);
        jdbc.update("INSERT INTO content.video_article (article_id) VALUES (?)", VIDEO_ARTICLE_ID);
        jdbc.update("""
                INSERT INTO content.video_episode (
                    article_id, title, position, video_asset_id, poster_asset_id, duration_ms
                ) VALUES (?, 'Episode', 0, ?, ?, 125000)
                """, VIDEO_ARTICLE_ID, VIDEO_ASSET_ID, VIDEO_COVER_ID);
        jdbc.update("INSERT INTO content.article_stat (article_id, view_count, like_count) VALUES (?, 5, 2)", VIDEO_ARTICLE_ID);

        jdbc.update("""
                INSERT INTO content.article (
                    id, author_id, article_type, status, visibility, title, summary, body_html, published_at
                ) VALUES (?, ?, 'MUSIC', 'PUBLISHED', 'PUBLIC', 'Music feed', 'Music summary', '', '2026-07-19T00:00:00Z')
                """, MUSIC_ARTICLE_ID, TEST_USER_ID);
        jdbc.update("""
                INSERT INTO content.music_article (article_id, album_title, album_artist)
                VALUES (?, 'Album', 'Album artist')
                """, MUSIC_ARTICLE_ID);
        jdbc.update("""
                INSERT INTO content.music_track (
                    article_id, title, artist, track_number, position, audio_asset_id, cover_asset_id, duration_ms
                ) VALUES (?, 'Track', 'Track artist', 1, 0, ?, ?, 185000)
                """, MUSIC_ARTICLE_ID, AUDIO_ASSET_ID, MUSIC_COVER_ID);
        jdbc.update("INSERT INTO content.article_stat (article_id, view_count, like_count) VALUES (?, 20, 8)", MUSIC_ARTICLE_ID);

        jdbc.update("""
                INSERT INTO content.article (
                    id, author_id, article_type, status, visibility, title, summary, body_html, published_at
                ) VALUES (?, ?, 'LITERATURE', 'PUBLISHED', 'UNLISTED', 'Hidden from feed', '', '', '2026-07-20T00:00:00Z')
                """, UNLISTED_ARTICLE_ID, TEST_USER_ID);
        jdbc.update("INSERT INTO content.literature_article (article_id, word_count, reading_minutes) VALUES (?, 100, 1)",
                UNLISTED_ARTICLE_ID);

        // 以下三类是为「按类型裁剪 join」的 SQL 变体准备的：每种类型的 feed SQL 都是
        // 独立拼出来的，不各喂一条真实数据就没法保证那几条 SQL 真的能跑。
        jdbc.update("""
                INSERT INTO content.article (
                    id, author_id, article_type, status, visibility, title, summary, body_html, published_at
                ) VALUES (?, ?, 'LITERATURE', 'PUBLISHED', 'PUBLIC', 'Literature feed', 'Literature summary', '', '2026-07-15T00:00:00Z')
                """, LITERATURE_ARTICLE_ID, TEST_USER_ID);
        jdbc.update("INSERT INTO content.literature_article (article_id, word_count, reading_minutes) VALUES (?, 4200, 21)",
                LITERATURE_ARTICLE_ID);
        jdbc.update("INSERT INTO content.article_stat (article_id, view_count, like_count) VALUES (?, 3, 1)", LITERATURE_ARTICLE_ID);

        jdbc.update("""
                INSERT INTO content.article (
                    id, author_id, article_type, status, visibility, title, summary, body_html, published_at
                ) VALUES (?, ?, 'GALLERY', 'PUBLISHED', 'PUBLIC', 'Gallery feed', 'Gallery summary', '', '2026-07-16T00:00:00Z')
                """, GALLERY_ARTICLE_ID, TEST_USER_ID);
        jdbc.update("INSERT INTO content.gallery_article (article_id, layout_style) VALUES (?, 'GRID')", GALLERY_ARTICLE_ID);
        jdbc.update("""
                INSERT INTO content.gallery_image (article_id, image_asset_id, thumbnail_asset_id, position, title)
                VALUES (?, ?, ?, 0, 'Page 1')
                """, GALLERY_ARTICLE_ID, GALLERY_IMAGE_ID, GALLERY_THUMBNAIL_ID);
        jdbc.update("INSERT INTO content.article_stat (article_id, view_count, like_count) VALUES (?, 4, 2)", GALLERY_ARTICLE_ID);

        jdbc.update("""
                INSERT INTO content.article (
                    id, author_id, article_type, status, visibility, title, summary, body_html, published_at
                ) VALUES (?, ?, 'GAME', 'PUBLISHED', 'PUBLIC', 'Game feed', 'Game summary', '', '2026-07-17T00:00:00Z')
                """, GAME_ARTICLE_ID, TEST_USER_ID);
        jdbc.update("INSERT INTO content.game_article (article_id, developer, engine) VALUES (?, 'Studio', 'Ren''Py')",
                GAME_ARTICLE_ID);
        Long releaseId = jdbc.queryForObject(
                "INSERT INTO content.game_release (article_id, version_name, position) VALUES (?, '1.0.0', 0) RETURNING id",
                Long.class, GAME_ARTICLE_ID);
        jdbc.update("""
                INSERT INTO content.game_package (article_id, release_id, asset_id, platform, architecture, position)
                VALUES (?, ?, ?, 'WINDOWS', 'ANY', 0)
                """, GAME_ARTICLE_ID, releaseId, GAME_PACKAGE_ASSET_ID);
        jdbc.update("INSERT INTO content.article_stat (article_id, view_count, like_count) VALUES (?, 2, 0)", GAME_ARTICLE_ID);
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.article_taxonomy WHERE dimension_id = ?", TAXO_DIM_ID);
        jdbc.update("DELETE FROM content.taxonomy_term WHERE dimension_id = ?", TAXO_DIM_ID);
        jdbc.update("DELETE FROM content.taxonomy_dimension WHERE id = ?", TAXO_DIM_ID);
        jdbc.update("DELETE FROM content.article WHERE id IN (?, ?, ?, ?, ?, ?)",
                VIDEO_ARTICLE_ID, MUSIC_ARTICLE_ID, UNLISTED_ARTICLE_ID,
                LITERATURE_ARTICLE_ID, GALLERY_ARTICLE_ID, GAME_ARTICLE_ID);
        jdbc.update("DELETE FROM content.media_asset WHERE id IN (?, ?, ?, ?, ?, ?, ?)",
                VIDEO_ASSET_ID, VIDEO_COVER_ID, AUDIO_ASSET_ID, MUSIC_COVER_ID,
                GALLERY_IMAGE_ID, GALLERY_THUMBNAIL_ID, GAME_PACKAGE_ASSET_ID);
        jdbc.update("DELETE FROM identity.user_account WHERE id = ?", TEST_USER_ID);
    }
}
