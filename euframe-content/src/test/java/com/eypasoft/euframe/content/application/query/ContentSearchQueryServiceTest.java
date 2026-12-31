package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.common.model.AuthorSummary;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.content.application.port.out.ArticleAuthorPort;
import com.eypasoft.euframe.content.application.port.out.ContentSearchReader;
import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.application.port.out.PreviewMediaDelivery;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.api.query.AuthorWorkSort;
import com.eypasoft.euframe.content.api.query.ContentSearchView;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 这份视图的作者展示信息。
 *
 * <p>钉住的是一个真实缺陷：作品列表与收藏列表原先只下发 authorId，前端拿不到
 * 昵称和头像，卡片上就是「有作品、没作者」。作者补齐放在这一层，
 * 所有消费方（作品、收藏、搜索）才是同一份口径。</p>
 */
class ContentSearchQueryServiceTest {

    @Test
    void blankSearchPreservesWindowWithoutQueryingContent() {
        var result = serviceWith(Map.of()).search("  ", null, 3, 60, false, ContentRating.GENERAL);
        assertEquals(2, result.number());
        assertEquals(50, result.size());
        assertEquals(false, result.first());
        org.mockito.Mockito.verifyNoInteractions(reader, assets);
    }

    private final ContentSearchReader reader = mock(ContentSearchReader.class);
    private final MediaAssetReader assets = mock(MediaAssetReader.class);
    private final MediaDeliveryPort delivery = PreviewMediaDelivery.of(asset ->
            new MediaDeliveryPort.AccessGrant("https://cdn.example/" + asset.storageKey(), Instant.EPOCH));

    /** 记录每次批量查询的入参，用来断言「一页一次」而不是逐条查。 */
    private final List<Set<Long>> authorLookups = new ArrayList<>();

    private ContentSearchQueryService serviceWith(Map<Long, AuthorSummary> directory) {
        ArticleAuthorPort port = new ArticleAuthorPort() {
            @Override public Optional<AuthorSummary> findById(long authorId) {
                return Optional.ofNullable(directory.get(authorId));
            }
            @Override public Map<Long, AuthorSummary> findByIds(Set<Long> authorIds) {
                authorLookups.add(Set.copyOf(authorIds));
                Map<Long, AuthorSummary> found = new java.util.LinkedHashMap<>();
                authorIds.forEach(id -> {
                    AuthorSummary author = directory.get(id);
                    if (author != null) found.put(id, author);
                });
                return found;
            }
        };
        when(assets.findAllById(any())).thenReturn(Map.of());
        return new ContentSearchQueryService(reader, assets, delivery, Optional.of(port));
    }

    private static ContentSearchReader.SearchRow row(long id, long authorId) {
        return new ContentSearchReader.SearchRow(
                id, authorId, "作品" + id, null, null, ArticleType.VIDEO, ArticleStatus.PUBLISHED,
                ContentRating.GENERAL, List.of(), 0, 0, Instant.EPOCH, Instant.EPOCH);
    }

    private static PageResult<ContentSearchReader.SearchRow> page(List<ContentSearchReader.SearchRow> rows) {
        return new PageResult<>(rows, rows.size(), 1, 0, 20, true, true, rows.isEmpty(), rows.size());
    }

    @Test
    void fillsAuthorNicknameAndAvatarOnAnAuthorsArticleList() {
        var service = serviceWith(Map.of(9L, new AuthorSummary(9, "阿绫", "https://cdn.example/a.png")));
        when(reader.findByAuthor(9, null, new PageWindow(0, 20), ContentRating.GENERAL))
                .thenReturn(page(List.of(row(1, 9))));

        var item = service.byAuthor(9, null, 1, 20, ContentRating.GENERAL).content().getFirst();

        assertEquals("阿绫", item.authorNickname());
        assertEquals("https://cdn.example/a.png", item.authorAvatar());
    }

    @Test
    void fillsAuthorsOnAFavouritesListWhereTheyDiffer() {
        // 收藏列表里的作者是别人，而且每条可能不同——这正是不能拿页面主人顶替的原因
        var service = serviceWith(Map.of(
                9L, new AuthorSummary(9, "阿绫", "https://cdn.example/a.png"),
                8L, new AuthorSummary(8, "天角落日", null)
        ));
        when(reader.findFavorites(7L, null, new PageWindow(0, 20), ContentRating.GENERAL))
                .thenReturn(page(List.of(row(1, 9), row(2, 8))));

        var items = service.favorites(7, null, 1, 20, ContentRating.GENERAL).content();

        assertEquals("阿绫", items.get(0).authorNickname());
        assertEquals("天角落日", items.get(1).authorNickname());
        assertNull(items.get(1).authorAvatar());
    }

    @Test
    void asksForEveryAuthorOfThePageInOneBatch() {
        // 逐条查就是一页 20 次往返；同一作者的作品列表去重后更应该只剩一个 id
        var service = serviceWith(Map.of(9L, new AuthorSummary(9, "阿绫", null)));
        when(reader.findByAuthor(9, null, new PageWindow(0, 20), ContentRating.GENERAL))
                .thenReturn(page(List.of(row(1, 9), row(2, 9), row(3, 9))));

        service.byAuthor(9, null, 1, 20, ContentRating.GENERAL);

        assertEquals(1, authorLookups.size());
        assertEquals(Set.of(9L), authorLookups.getFirst());
    }

    @Test
    void leavesAuthorFieldsNullWhenTheAccountIsGone() {
        // 作者注销/被删时列表仍要出得来，而不是整页 500
        var service = serviceWith(Map.of());
        when(reader.findByAuthor(9, null, new PageWindow(0, 20), ContentRating.GENERAL))
                .thenReturn(page(List.of(row(1, 9))));

        var item = service.byAuthor(9, null, 1, 20, ContentRating.GENERAL).content().getFirst();

        assertNull(item.authorNickname());
        assertNull(item.authorAvatar());
        assertEquals(9, item.authorId());
    }

    @Test
    void forwardsTypeAndTrimmedKeywordOnFavoritesQuery() {
        var service = serviceWith(Map.of(9L, new AuthorSummary(9, "阿绫", "https://cdn.example/a.png")));
        when(reader.findFavorites(7L, 7L, 55L, ArticleType.VIDEO, "starlight", new PageWindow(0, 20), ContentRating.GENERAL))
                .thenReturn(page(List.of(row(1, 9))));

        var items = service.favorites(7, 7L, 55L, ArticleType.VIDEO, "  starlight  ", 1, 20, ContentRating.GENERAL).content();

        assertEquals(1, items.size());
        assertEquals("阿绫", items.getFirst().authorNickname());
    }

    @Test
    void treatsBlankFavoritesKeywordAsUnfiltered() {
        var service = serviceWith(Map.of(9L, new AuthorSummary(9, "阿绫", null)));
        when(reader.findFavorites(7L, null, 55L, new PageWindow(0, 20), ContentRating.GENERAL))
                .thenReturn(page(List.of(row(1, 9))));

        var items = service.favorites(7, null, 55L, null, "   ", 1, 20, ContentRating.GENERAL).content();

        assertEquals(1, items.size());
    }

    @Test
    void staysUsableWithoutTheUserModule() {
        // 用户模块可以整个不部署：作者信息留空，查询本身照常
        when(assets.findAllById(any())).thenReturn(Map.of());
        var service = new ContentSearchQueryService(reader, assets, delivery, Optional.empty());
        when(reader.findByAuthor(9, null, new PageWindow(0, 20), ContentRating.GENERAL))
                .thenReturn(page(List.of(row(1, 9))));

        var item = service.byAuthor(9, null, 1, 20, ContentRating.GENERAL).content().getFirst();

        assertNull(item.authorNickname());
        assertEquals("作品1", item.title());
    }

    @Test
    void forwardsSortAndTrimmedKeywordOnAuthorWorksQuery() {
        var service = serviceWith(Map.of(9L, new AuthorSummary(9, "阿绫", "https://cdn.example/a.png")));
        when(reader.findByAuthor(9L, ArticleType.VIDEO, AuthorWorkSort.VIEWS, "starlight",
                new PageWindow(0, 20), ContentRating.GENERAL))
                .thenReturn(page(List.of(row(1, 9))));

        var items = service.byAuthor(9L, ArticleType.VIDEO, AuthorWorkSort.VIEWS, "  starlight  ",
                1, 20, ContentRating.GENERAL).content();

        assertEquals(1, items.size());
        assertEquals("阿绫", items.getFirst().authorNickname());
    }

    @Test
    void treatsBlankAuthorKeywordWithLatestSortAsUnfiltered() {
        var service = serviceWith(Map.of(9L, new AuthorSummary(9, "阿绫", null)));
        when(reader.findByAuthor(9L, null, new PageWindow(0, 20), ContentRating.GENERAL))
                .thenReturn(page(List.of(row(1, 9))));

        var items = service.byAuthor(9L, null, AuthorWorkSort.LATEST, "   ",
                1, 20, ContentRating.GENERAL).content();

        assertEquals(1, items.size());
    }

    @Test
    void cachesCanonicalTop20TrendingTagsPerRatingAndSlicesInMemory() {
        var service = serviceWith(Map.of());
        List<ContentSearchReader.TrendingTagRow> generalRows = IntStream.rangeClosed(1, 20)
                .mapToObj(i -> new ContentSearchReader.TrendingTagRow(i, "gen-" + i, 100L - i, 200.0 - i))
                .toList();
        List<ContentSearchReader.TrendingTagRow> adultRows = IntStream.rangeClosed(1, 12)
                .mapToObj(i -> new ContentSearchReader.TrendingTagRow(100L + i, "adult-" + i, 50L - i, 300.0 - i))
                .toList();
        when(reader.trendingTags(20, ContentRating.GENERAL)).thenReturn(generalRows);
        when(reader.trendingTags(20, ContentRating.ADULT)).thenReturn(adultRows);

        assertTrue(service.trendingTags(0, ContentRating.GENERAL).isEmpty());
        assertTrue(service.trendingTags(-5, ContentRating.GENERAL).isEmpty());
        verifyNoInteractions(reader);

        List<ContentSearchView.TrendingTag> firstFive = service.trendingTags(5, ContentRating.GENERAL);
        List<ContentSearchView.TrendingTag> firstTen = service.trendingTags(10, ContentRating.GENERAL);
        List<ContentSearchView.TrendingTag> nullRatingTen = service.trendingTags(10, null);
        List<ContentSearchView.TrendingTag> cappedAtTwenty = service.trendingTags(50, ContentRating.GENERAL);
        List<ContentSearchView.TrendingTag> adultFive = service.trendingTags(5, ContentRating.ADULT);

        assertEquals(5, firstFive.size());
        assertEquals(10, firstTen.size());
        assertEquals(firstTen, nullRatingTen);
        assertEquals(firstFive, firstTen.subList(0, 5));
        assertEquals(20, cappedAtTwenty.size());
        assertEquals("gen-1", firstFive.getFirst().name());
        assertEquals("gen-20", cappedAtTwenty.getLast().name());
        assertEquals(5, adultFive.size());
        assertEquals("adult-1", adultFive.getFirst().name());

        verify(reader, times(1)).trendingTags(20, ContentRating.GENERAL);
        verify(reader, times(1)).trendingTags(20, ContentRating.ADULT);
    }

    @Test
    void isolatesTrendingTagCacheByEnabledArticleTypes() {
        AtomicReference<RuntimeSettingsProvider.FeatureModules> modules =
                new AtomicReference<>(RuntimeSettingsProvider.FeatureModules.ALL_ENABLED);
        RuntimeSettingsProvider settings = settingsWithModules(modules);
        var service = new ContentSearchQueryService(reader, assets, delivery, Optional.empty(), settings, Clock.systemUTC());

        when(reader.trendingTags(20, ContentRating.GENERAL))
                .thenReturn(List.of(new ContentSearchReader.TrendingTagRow(1L, "all-types-tag", 10L, 12.0)))
                .thenReturn(List.of(new ContentSearchReader.TrendingTagRow(2L, "no-literature-tag", 4L, 5.0)));

        var allEnabledFirst = service.trendingTags(5, ContentRating.GENERAL);
        assertEquals(List.of("all-types-tag"), allEnabledFirst.stream().map(ContentSearchView.TrendingTag::name).toList());

        modules.set(new RuntimeSettingsProvider.FeatureModules(true, true, true, false, true, true, true, true));
        var withoutLiterature = service.trendingTags(5, ContentRating.GENERAL);
        assertEquals(List.of("no-literature-tag"), withoutLiterature.stream().map(ContentSearchView.TrendingTag::name).toList());

        // Switching back to ALL_ENABLED still hits the original cached entry without another reader call.
        modules.set(RuntimeSettingsProvider.FeatureModules.ALL_ENABLED);
        var allEnabledAgain = service.trendingTags(1, ContentRating.GENERAL);
        assertEquals(List.of("all-types-tag"), allEnabledAgain.stream().map(ContentSearchView.TrendingTag::name).toList());

        verify(reader, times(2)).trendingTags(20, ContentRating.GENERAL);
    }

    @Test
    void refreshesTrendingTagCacheAfterTtlExpiry() {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        var service = new ContentSearchQueryService(
                reader, assets, delivery, Optional.empty(), RuntimeSettingsProvider.DEFAULTS, clock
        );
        when(reader.trendingTags(20, ContentRating.GENERAL))
                .thenReturn(List.of(new ContentSearchReader.TrendingTagRow(1L, "v1", 5L, 10.0)))
                .thenReturn(List.of(new ContentSearchReader.TrendingTagRow(2L, "v2", 8L, 20.0)));

        assertEquals("v1", service.trendingTags(5, ContentRating.GENERAL).getFirst().name());
        clock.advanceSeconds(59);
        assertEquals("v1", service.trendingTags(10, ContentRating.GENERAL).getFirst().name());
        clock.advanceSeconds(1);
        assertEquals("v2", service.trendingTags(5, ContentRating.GENERAL).getFirst().name());

        verify(reader, times(2)).trendingTags(20, ContentRating.GENERAL);
    }

    @Test
    void coalescesConcurrentTrendingTagRefreshesPerKey() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(reader.trendingTags(20, ContentRating.GENERAL)).thenAnswer(invocation -> {
            calls.incrementAndGet();
            entered.countDown();
            assertTrue(release.await(5, TimeUnit.SECONDS));
            return IntStream.rangeClosed(1, 10)
                    .mapToObj(i -> new ContentSearchReader.TrendingTagRow(i, "tag-" + i, 20L - i, 50.0 - i))
                    .toList();
        });
        var service = serviceWith(Map.of());
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<List<ContentSearchView.TrendingTag>> f1 = pool.submit(() -> service.trendingTags(5, ContentRating.GENERAL));
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            Future<List<ContentSearchView.TrendingTag>> f2 = pool.submit(() -> service.trendingTags(10, ContentRating.GENERAL));
            Thread.sleep(50);
            release.countDown();

            List<ContentSearchView.TrendingTag> r1 = f1.get(5, TimeUnit.SECONDS);
            List<ContentSearchView.TrendingTag> r2 = f2.get(5, TimeUnit.SECONDS);

            assertEquals(1, calls.get());
            assertEquals(5, r1.size());
            assertEquals(10, r2.size());
            assertEquals(r1, r2.subList(0, 5));
        } finally {
            pool.shutdownNow();
        }
    }

    private static RuntimeSettingsProvider settingsWithModules(
            AtomicReference<RuntimeSettingsProvider.FeatureModules> modules
    ) {
        return new RuntimeSettingsProvider() {
            @Override public boolean allowRegistration() { return true; }
            @Override public boolean requireEmailVerification() { return false; }
            @Override public String siteName() { return "EUFrame"; }
            @Override public String defaultAvatarUrl() { return ""; }
            @Override public boolean allowComments() { return true; }
            @Override public boolean allowDanmaku() { return true; }
            @Override public boolean requireReviewBeforePublish() { return true; }
            @Override public boolean mallEnabled() { return true; }
            @Override public boolean allowPointsPayment() { return true; }
            @Override public boolean requireProductReview() { return true; }
            @Override public java.math.BigDecimal minWithdrawAmount() { return java.math.BigDecimal.TEN; }
            @Override public QqOAuthSettings qqOAuth() { return RuntimeSettingsProvider.DEFAULTS.qqOAuth(); }
            @Override public String siteUrl() { return ""; }
            @Override public EpaySettings epay() { return RuntimeSettingsProvider.DEFAULTS.epay(); }
            @Override public DownloadPolicy downloadPolicy() { return RuntimeSettingsProvider.DEFAULTS.downloadPolicy(); }
            @Override public com.eypasoft.euframe.common.model.UploadPolicy uploadPolicy() {
                return RuntimeSettingsProvider.DEFAULTS.uploadPolicy();
            }
            @Override public FeatureModules featureModules() { return modules.get(); }
        };
    }

    private static final class MutableClock extends Clock {
        private Instant current;

        private MutableClock(Instant initial) {
            this.current = initial;
        }

        void advanceSeconds(long seconds) {
            this.current = this.current.plusSeconds(seconds);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }
}
