package com.eypasoft.euframe.recommendation.engine.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageSizePolicy;
import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.content.application.port.in.GetContentFeedUseCase;
import com.eypasoft.euframe.content.application.port.in.ListContentByIdsUseCase;
import com.eypasoft.euframe.content.application.query.ContentFeedView;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.recommendation.engine.application.port.in.GetRecommendationsUseCase;
import com.eypasoft.euframe.recommendation.engine.application.port.in.RecommendationViewer;
import com.eypasoft.euframe.recommendation.engine.application.port.out.RecommendationSessionStore;
import com.eypasoft.euframe.recommendation.engine.application.query.RecommendationPage;
import com.eypasoft.euframe.recommendation.engine.domain.RankingWeights;
import com.eypasoft.euframe.recommendation.engine.domain.RecommendationSession;
import com.eypasoft.euframe.recommendation.engine.domain.RecommendedArticle;
import com.eypasoft.euframe.recommendation.engine.domain.SessionPosition;
import com.eypasoft.euframe.recommendation.privacy.application.port.in.ManagePrivacySettingUseCase;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 首页「推荐」。
 *
 * <ul>
 *   <li>游客、关掉个性化的人：热度排序（与首页热度同一口径、同一份第一页缓存），不碰任何个人数据；</li>
 *   <li>其他人：按种子排一次会话（{@value #SESSION_SIZE} 部），翻页就是在里面往后切。第一页不带种子时
 *       生成新的——每次进首页都是新鲜的一批；换一换就是换一个种子。每张卡片带推荐理由
 *       （{@link RecommendationReasons}），第一次给他看的按理由记曝光（{@link HomeFeedMetricsService}）。</li>
 * </ul>
 *
 * <p>会话过期或被作废以后接着翻，用同一个种子重排一份、从头给：刚才看过的已记为曝光，会被降权挪到后面，
 * 前端再按 id 去重，不会一页页重复。他的点赞、收藏、关注一变，会话就被作废（见 RecommendationCachePort），
 * 接着翻到的就是按新输入排的。</p>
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
    private final HomeFeedMetricsService metrics;
    private final BusinessClock clock;

    public RecommendationService(GetContentFeedUseCase contentFeed,
                                 ListContentByIdsUseCase contentCards,
                                 ManagePrivacySettingUseCase privacy,
                                 SignalCollector signals,
                                 RecommendationPipeline pipeline,
                                 RecommendationSessionStore sessions,
                                 RecommendationReasons reasons,
                                 HomeFeedMetricsService metrics,
                                 BusinessClock clock) {
        this.contentFeed = contentFeed;
        this.contentCards = contentCards;
        this.privacy = privacy;
        this.signals = signals;
        this.pipeline = pipeline;
        this.sessions = sessions;
        this.reasons = reasons;
        this.metrics = metrics;
        this.clock = clock;
    }

    @Override
    public RecommendationPage page(RecommendationViewer viewer, String cursor, int size, Long seed) {
        int pageSize = PageSizePolicy.PUBLIC.resolve(size);
        if (viewer.isGuest() || !privacy.settingOf(viewer.userId()).personalizedEnabled()) {
            ContentFeedView.Page trending = contentFeed.getFeed(
                    null, TRENDING_SORT, cursor, pageSize, viewer.contentRating(), null, seed);
            // 带回请求里的种子：前端据此重新验证第一页，拿到的还是这一个打乱顺序
            return new RecommendationPage(trending.items(), trending.nextCursor(), trending.hasMore(), pageSize,
                    seed, false, List.of());
        }
        return personalized(viewer.userId(), viewer.contentRating(), cursor, pageSize, seed);
    }

    private RecommendationPage personalized(long userId, ContentRating rating, String cursor, int pageSize, Long seed) {
        SessionPosition position = cursor == null || cursor.isBlank() ? null : SessionPosition.fromCursor(cursor);
        if (seed != null && seed <= 0) throw new BusinessException(400, "推荐种子无效");
        // 游标说一个种子、请求又说另一个：说不清要接着哪一串翻，拒绝而不是猜
        if (position != null && seed != null && position.seed() != seed) {
            throw new BusinessException(400, "推荐游标与种子不一致");
        }
        long sessionSeed = position != null ? position.seed() : seed != null ? seed : newSeed();

        int offset = position == null ? 0 : position.offset();
        RecommendationSession session = sessions.find(userId)
                .filter(existing -> existing.matches(sessionSeed, rating))
                .orElse(null);
        if (session == null) {
            session = new RecommendationSession(sessionSeed, rating, pipeline.recommend(
                    signals.collect(userId), rating, sessionSeed, sessions.recentlyExposed(userId),
                    SESSION_SIZE, clock.now(), RankingWeights.DEFAULT));
            sessions.save(userId, session);
            offset = 0;
        }

        List<RecommendedArticle> ranked = session.articles();
        int from = Math.min(offset, ranked.size());
        int to = Math.min(from + pageSize, ranked.size());
        List<RecommendedArticle> slice = ranked.subList(from, to);
        List<ContentFeedView.Item> items = contentCards.listVisible(ids(slice), rating);
        List<RecommendedArticle> shown = shown(slice, items);
        if (!shown.isEmpty()) {
            Set<Long> firstShown = sessions.markExposed(userId, ids(shown));
            metrics.recordImpressions(shown.stream().filter(article -> firstShown.contains(article.articleId())).toList());
        }
        boolean hasMore = to < ranked.size();
        return new RecommendationPage(items, hasMore ? new SessionPosition(sessionSeed, to).toCursor() : null,
                hasMore, pageSize, sessionSeed, true, reasons.describe(shown, rating));
    }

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
