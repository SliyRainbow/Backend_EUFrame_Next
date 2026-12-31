package com.eypasoft.euframe.recommendation.engine.application;

import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;

import com.eypasoft.euframe.content.api.query.ContentScope;
import com.eypasoft.euframe.content.api.ContentFeatureQuery;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageSizePolicy;
import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.content.api.GetContentFeedUseCase;
import com.eypasoft.euframe.content.api.ListContentByIdsUseCase;
import com.eypasoft.euframe.content.api.query.ContentFeedView;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.recommendation.engine.application.port.in.GetRecommendationsUseCase;
import com.eypasoft.euframe.recommendation.engine.application.port.in.RecommendationViewer;
import com.eypasoft.euframe.recommendation.engine.application.port.out.RecommendationSessionStore;
import com.eypasoft.euframe.recommendation.engine.application.query.RecommendationPage;
import com.eypasoft.euframe.recommendation.engine.domain.RankingWeights;
import com.eypasoft.euframe.recommendation.engine.domain.RecommendationSession;
import com.eypasoft.euframe.recommendation.engine.domain.RecommendedArticle;
import com.eypasoft.euframe.recommendation.engine.domain.SessionPosition;
import com.eypasoft.euframe.recommendation.privacy.application.port.in.ManagePrivacySettingUseCase;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 首页与分区共用的推荐分页服务。
 *
 * <p>游客及关闭个性化的用户读取完整目录的加权轮换；个性化推荐按用户、范围和种子生成会话。
 * 卡片理由由 {@link RecommendationReasons} 提供，实际曝光通过独立上报记录。</p>
 *
 * <p>会话失效后使用原种子重算，从新批次的第一页返回；客户端依据批次标识清理旧分页。</p>
 */
@Service
public class RecommendationService implements GetRecommendationsUseCase {
    /** 一次会话排多少部：每页 20 条是 15 页。 */
    static final int SESSION_SIZE = 300;
    private static final String TRENDING_SORT = "trending";

    private final GetContentFeedUseCase contentFeed;
    private final ListContentByIdsUseCase contentCards;
    private final ManagePrivacySettingUseCase privacy;
    private final SignalCollector signals;
    private final RecommendationPipeline pipeline;
    private final RecommendationSessionStore sessions;
    private final RecommendationReasons reasons;
    private final BusinessClock clock;
    private final ContentFeatureQuery scopedFeatures;
    private final DailyDiscoveryFeedCache dailyDiscoveryCache;

    public RecommendationService(GetContentFeedUseCase contentFeed,
                                 ListContentByIdsUseCase contentCards,
                                 ManagePrivacySettingUseCase privacy,
                                 SignalCollector signals,
                                 RecommendationPipeline pipeline,
                                 RecommendationSessionStore sessions,
                                 RecommendationReasons reasons,
                                 BusinessClock clock, ContentFeatureQuery scopedFeatures,
                                 RuntimeSettingsProvider settings) {
        this(contentFeed, contentCards, privacy, signals, pipeline, sessions, reasons, clock, scopedFeatures,
                new DailyDiscoveryFeedCache(contentFeed, clock, settings));
    }

    @Autowired
    public RecommendationService(GetContentFeedUseCase contentFeed,
                                 ListContentByIdsUseCase contentCards,
                                 ManagePrivacySettingUseCase privacy,
                                 SignalCollector signals,
                                 RecommendationPipeline pipeline,
                                 RecommendationSessionStore sessions,
                                 RecommendationReasons reasons,
                                 BusinessClock clock, ContentFeatureQuery scopedFeatures,
                                 DailyDiscoveryFeedCache dailyDiscoveryCache) {
        this.contentFeed = contentFeed;
        this.contentCards = contentCards;
        this.privacy = privacy;
        this.signals = signals;
        this.pipeline = pipeline;
        this.sessions = sessions;
        this.reasons = reasons;
        this.clock = clock;
        this.scopedFeatures = scopedFeatures;
        this.dailyDiscoveryCache = dailyDiscoveryCache;
    }

    @Override
    public RecommendationPage page(RecommendationViewer viewer, String cursor, int size, Long seed, ContentScope scope) {
        int pageSize = PageSizePolicy.PUBLIC.resolve(size);
        if (viewer.isGuest() || !privacy.settingOf(viewer.userId()).personalizedEnabled()) {
            boolean blankCursor = cursor == null || cursor.isBlank();
            if (blankCursor && seed == null) {
                return dailyDiscoveryCache.firstPage(scope, pageSize, viewer.contentRating());
            }
            ContentFeedView.Page trending = contentFeed.getFeed(
                    scope.type() == null ? null : scope.type().name(), TRENDING_SORT, cursor, pageSize,
                    viewer.contentRating(), scope.category(), seed);
            // 带回请求里的种子：前端据此重新验证第一页，拿到的还是这一个打乱顺序
            return new RecommendationPage(trending.items(), trending.nextCursor(), trending.hasMore(), pageSize,
                    seed, false, List.of());
        }
        return personalized(viewer.userId(), viewer.contentRating(), cursor, pageSize, seed, scope);
    }

    private RecommendationPage personalized(long userId, ContentRating rating, String cursor, int pageSize, Long seed, ContentScope scope) {
        SessionPosition position = cursor == null || cursor.isBlank() ? null : SessionPosition.fromCursor(cursor);
        if (position != null && !position.scope().equals(scope)) {
            throw new BusinessException(400, "推荐游标与当前分区或分类不匹配");
        }
        if (seed != null && seed <= 0) throw new BusinessException(400, "推荐种子无效");
        // 游标说一个种子、请求又说另一个：说不清要接着哪一串翻，拒绝而不是猜
        if (position != null && seed != null && position.seed() != seed) {
            throw new BusinessException(400, "推荐游标与种子不一致");
        }
        long sessionSeed = position != null ? position.seed() : seed != null ? seed : newSeed();

        int offset = position == null ? 0 : position.offset();
        RecommendationSession session = sessions.find(userId, scope)
                .filter(existing -> existing.matches(sessionSeed, rating, scope))
                .orElse(null);
        if (session == null) {
            session = new RecommendationSession(sessionSeed, rating, pipeline.recommend(
                    signals.collect(userId), rating, sessionSeed, sessions.recentlyExposed(userId),
                    SESSION_SIZE, clock.now(), RankingWeights.DEFAULT, scope), scope);
            sessions.save(userId, session);
            offset = 0;
        }

        if (position != null && !position.batchId().equals(session.batchId())) offset = 0;
        List<RecommendedArticle> ranked = session.articles();
        int from = Math.min(offset, ranked.size());
        VisiblePage page = visiblePage(ranked, from, pageSize, rating, scope);
        int to = page.nextOffset();
        List<ContentFeedView.Item> items = page.items();
        List<RecommendedArticle> shown = shown(ranked.subList(from, to), items);
        boolean hasMore = to < ranked.size();
        return new RecommendationPage(items, hasMore ? new SessionPosition(sessionSeed, to, scope, session.batchId()).toCursor() : null,
                hasMore, pageSize, sessionSeed, true, reasons.describe(shown, rating), session.batchId());
    }

    /** 缓存期间下架或移出分类的作品不再展示，按批次补足当前页。 */
    private VisiblePage visiblePage(List<RecommendedArticle> ranked, int offset, int size,
                                    ContentRating rating, ContentScope scope) {
        List<ContentFeedView.Item> items = new ArrayList<>(size);
        int next = offset;
        while (next < ranked.size() && items.size() < size) {
            List<Long> batch = ids(ranked.subList(next, Math.min(next + size, ranked.size())));
            Set<Long> allowed = ContentScope.ALL.equals(scope) ? Set.copyOf(batch)
                    : scopedFeatures.features(batch, rating, scope).keySet();
            Map<Long, ContentFeedView.Item> visible = new HashMap<>();
            contentCards.listVisible(batch.stream().filter(allowed::contains).toList(), rating)
                    .forEach(item -> visible.put(Long.parseLong(item.id()), item));
            for (long id : batch) {
                next++;
                ContentFeedView.Item item = visible.get(id);
                if (item != null) items.add(item);
                if (items.size() == size) break;
            }
        }
        return new VisiblePage(List.copyOf(items), next);
    }

    private record VisiblePage(List<ContentFeedView.Item> items, int nextOffset) { }

    /** 这一页真正出了卡片的那些（他现在看不到的已被略去），与卡片同序。 */
    private static List<RecommendedArticle> shown(List<RecommendedArticle> slice, List<ContentFeedView.Item> cards) {
        Map<Long, RecommendedArticle> byId = new HashMap<>();
        slice.forEach(article -> byId.put(article.articleId(), article));
        return cards.stream().map(card -> byId.get(Long.parseLong(card.id()))).filter(Objects::nonNull).toList();
    }

    private static List<Long> ids(List<RecommendedArticle> articles) {
        return articles.stream().map(RecommendedArticle::articleId).toList();
    }

    /** 与前端 randomFeedSeed 同一个范围（正的 32 位整数），JSON 里不会丢精度。 */
    private static long newSeed() {
        return ThreadLocalRandom.current().nextLong(1, Integer.MAX_VALUE);
    }
}
