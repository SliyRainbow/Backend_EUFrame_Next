package com.eypasoft.euframe.recommendation.engine.application;

import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.content.api.ContentFeatureQuery;
import com.eypasoft.euframe.content.api.ContentTagQuery;
import com.eypasoft.euframe.content.api.GetContentFeedUseCase;
import com.eypasoft.euframe.content.api.ListContentByIdsUseCase;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.api.query.ContentFeedView;
import com.eypasoft.euframe.content.api.query.ContentScope;
import com.eypasoft.euframe.recommendation.engine.application.port.in.RecommendationViewer;
import com.eypasoft.euframe.recommendation.engine.application.port.out.RecommendationSessionStore;
import com.eypasoft.euframe.recommendation.engine.application.query.RecommendationPage;
import com.eypasoft.euframe.recommendation.privacy.application.port.in.ManagePrivacySettingUseCase;
import com.eypasoft.euframe.recommendation.privacy.domain.PrivacySetting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.cache.interceptor.CacheResolver;
import org.springframework.cache.interceptor.SimpleCacheResolver;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Verifies that {@link RecommendationService} shares the {@code content-feed} daily discovery page-1 cache
 * across guests and non-personalized logged-in users via {@link DailyDiscoveryFeedCache}, while bypassing
 * caching for client-supplied seeds and paginated cursors.
 */
class DailyDiscoveryFeedCacheTest {
    private static final Instant NOW = Instant.parse("2026-09-25T00:00:00Z");

    private AnnotationConfigApplicationContext context;
    private RecommendationService service;
    private CountingTrendingFeed contentFeed;
    private AtomicReference<RuntimeSettingsProvider.FeatureModules> featureModules;

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigApplicationContext(TestConfig.class);
        service = context.getBean(RecommendationService.class);
        contentFeed = context.getBean(CountingTrendingFeed.class);
        featureModules = context.getBean(FeatureModulesHolder.class).current;
    }

    @AfterEach
    void tearDown() {
        if (context != null) context.close();
    }

    @Test
    void guestAndNonPersonalizedMemberShareDailyDiscoveryFirstPageCache() {
        RecommendationPage guestPage = service.page(
                RecommendationViewer.guest(ContentRating.GENERAL), null, 20, null, ContentScope.ALL);
        RecommendationPage memberPage = service.page(
                RecommendationViewer.member(42L, ContentRating.GENERAL), "   ", 20, null, ContentScope.ALL);

        assertThat(contentFeed.calls.get()).isEqualTo(1);
        assertThat(memberPage).isEqualTo(guestPage);
        assertThat(memberPage.personalized()).isFalse();
        assertThat(memberPage.seed()).isPositive();
    }

    @Test
    void cacheSeparatesByRatingScopePageSizeAndContentMask() {
        service.page(RecommendationViewer.guest(ContentRating.GENERAL), null, 20, null, ContentScope.ALL);
        service.page(RecommendationViewer.member(42L, ContentRating.TEEN), null, 20, null, ContentScope.ALL);
        service.page(RecommendationViewer.member(42L, ContentRating.GENERAL), null, 10, null, ContentScope.ALL);
        service.page(RecommendationViewer.member(42L, ContentRating.GENERAL), null, 20, null,
                new ContentScope(ArticleType.LITERATURE, null));
        featureModules.set(new RuntimeSettingsProvider.FeatureModules(
                false, true, true, true, true, true, true, true));
        service.page(RecommendationViewer.member(42L, ContentRating.GENERAL), null, 20, null, ContentScope.ALL);

        assertThat(contentFeed.calls.get()).isEqualTo(5);
    }

    @Test
    void clientSuppliedSeedAndNonBlankCursorBypassCache() {
        service.page(RecommendationViewer.guest(ContentRating.GENERAL), null, 20, null, ContentScope.ALL);
        assertThat(contentFeed.calls.get()).isEqualTo(1);

        // Client-supplied seed must not be cached
        service.page(RecommendationViewer.guest(ContentRating.GENERAL), null, 20, 777L, ContentScope.ALL);
        service.page(RecommendationViewer.guest(ContentRating.GENERAL), null, 20, 777L, ContentScope.ALL);
        assertThat(contentFeed.calls.get()).isEqualTo(3);

        // Non-blank cursor (page 2+) must not be cached
        service.page(RecommendationViewer.member(42L, ContentRating.GENERAL), "cursor-p2", 20, null, ContentScope.ALL);
        service.page(RecommendationViewer.member(42L, ContentRating.GENERAL), "cursor-p2", 20, null, ContentScope.ALL);
        assertThat(contentFeed.calls.get()).isEqualTo(5);
    }

    @Configuration
    @EnableCaching
    static class TestConfig {
        @Bean
        CacheManager cacheManager() {
            return new ConcurrentMapCacheManager("content-feed");
        }

        @Bean("revisionCacheResolver")
        CacheResolver revisionCacheResolver(CacheManager cacheManager) {
            return new SimpleCacheResolver(cacheManager);
        }

        @Bean
        CountingTrendingFeed contentFeed() {
            return new CountingTrendingFeed();
        }

        @Bean
        FeatureModulesHolder featureModulesHolder() {
            return new FeatureModulesHolder();
        }

        @Bean
        RuntimeSettingsProvider settings(FeatureModulesHolder holder) {
            RuntimeSettingsProvider mock = mock(RuntimeSettingsProvider.class);
            when(mock.featureModules()).thenAnswer(ignored -> holder.current.get());
            return mock;
        }

        @Bean
        BusinessClock clock() {
            return new BusinessClock() {
                @Override public Instant now() { return NOW; }
                @Override public LocalDate today() { return LocalDate.of(2026, 9, 25); }
                @Override public Instant startOfDay(LocalDate date) { return NOW; }
            };
        }

        @Bean
        DailyDiscoveryFeedCache dailyDiscoveryFeedCache(CountingTrendingFeed contentFeed,
                                                        BusinessClock clock,
                                                        RuntimeSettingsProvider settings) {
            return new DailyDiscoveryFeedCache(contentFeed, clock, settings);
        }

        @Bean
        RecommendationService recommendationService(CountingTrendingFeed contentFeed,
                                                    BusinessClock clock,
                                                    DailyDiscoveryFeedCache dailyDiscoveryFeedCache) {
            ManagePrivacySettingUseCase nonPersonalizedPrivacy = new ManagePrivacySettingUseCase() {
                @Override public PrivacySetting settingOf(long userId) { return new PrivacySetting(true, false); }
                @Override public PrivacySetting update(long userId, PrivacySetting next) { return next; }
            };
            ContentFeatureQuery features = mock(ContentFeatureQuery.class);
            ContentTagQuery tags = mock(ContentTagQuery.class);
            return new RecommendationService(
                    contentFeed,
                    mock(ListContentByIdsUseCase.class),
                    nonPersonalizedPrivacy,
                    mock(SignalCollector.class),
                    mock(RecommendationPipeline.class),
                    mock(RecommendationSessionStore.class),
                    new RecommendationReasons(features, tags),
                    clock,
                    features,
                    dailyDiscoveryFeedCache
            );
        }
    }

    static final class FeatureModulesHolder {
        final AtomicReference<RuntimeSettingsProvider.FeatureModules> current =
                new AtomicReference<>(RuntimeSettingsProvider.FeatureModules.ALL_ENABLED);
    }

    static final class CountingTrendingFeed implements GetContentFeedUseCase {
        final AtomicInteger calls = new AtomicInteger();

        @Override
        public ContentFeedView.Page getFeed(String type, String sort, String cursor, int size,
                                            ContentRating viewerRating, String category, Long seed) {
            int n = calls.incrementAndGet();
            return new ContentFeedView.Page(
                    List.of(RecommendationServiceTest.card(1000L + n)), "next-" + n, true, size);
        }
    }
}
