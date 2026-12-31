package com.eypasoft.euframe.recommendation.engine.application;

import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.content.api.GetContentFeedUseCase;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.api.query.ContentFeedView;
import com.eypasoft.euframe.content.api.query.ContentScope;
import com.eypasoft.euframe.recommendation.engine.application.query.RecommendationPage;
import org.springframework.cache.annotation.CacheConfig;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 游客与关闭个性化用户的每日默认发现首页缓存。
 *
 * <p>独立为 Spring Bean 避免 {@link RecommendationService} 同类自调用绕过缓存代理，
 * 且仅缓存未携带游标与调用方种子的首页请求，避免任意客户端种子导致缓存键无限膨胀。</p>
 */
@Component
@CacheConfig(cacheResolver = "revisionCacheResolver")
public class DailyDiscoveryFeedCache {
    private static final String TRENDING_SORT = "trending";

    private final GetContentFeedUseCase contentFeed;
    private final BusinessClock clock;
    private final RuntimeSettingsProvider settings;

    public DailyDiscoveryFeedCache(GetContentFeedUseCase contentFeed,
                                   BusinessClock clock,
                                   RuntimeSettingsProvider settings) {
        this.contentFeed = contentFeed;
        this.clock = clock;
        this.settings = settings;
    }

    @Cacheable(
            cacheNames = "content-feed",
            key = "'discovery|' + #scope.key() + '|' + #pageSize + '|' + #rating + '|' + #root.target.contentMask()",
            sync = true
    )
    public RecommendationPage firstPage(ContentScope scope, int pageSize, ContentRating rating) {
        long discoverySeed = dailySeed(scope);
        ContentFeedView.Page trending = contentFeed.getFeed(
                scope.type() == null ? null : scope.type().name(), TRENDING_SORT, null, pageSize,
                rating, scope.category(), discoverySeed);
        // 带回每日发现种子：前端据此重新验证第一页时仍沿用同一顺序
        return new RecommendationPage(trending.items(), trending.nextCursor(), trending.hasMore(), pageSize,
                discoverySeed, false, List.of());
    }

    public String contentMask() {
        return RuntimeSettingsProvider.FeatureModules.of(settings).contentMask();
    }

    private long dailySeed(ContentScope scope) {
        return Math.floorMod(31 * clock.today().toEpochDay() + scope.key().hashCode(), Integer.MAX_VALUE - 1L) + 1;
    }
}
