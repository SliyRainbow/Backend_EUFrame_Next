package com.eypasoft.euframe.recommendation.history.application;

import com.eypasoft.euframe.common.model.PageSizePolicy;
import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.common.service.ScheduledTaskRunner;
import com.eypasoft.euframe.common.utils.SearchKeywords;
import com.eypasoft.euframe.content.api.ContentFeatureQuery;
import com.eypasoft.euframe.content.api.ListContentByIdsUseCase;
import com.eypasoft.euframe.content.api.query.ContentFeedView;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.recommendation.history.application.port.in.CoViewQuery;
import com.eypasoft.euframe.recommendation.history.application.port.in.ManageViewHistoryUseCase;
import com.eypasoft.euframe.recommendation.history.application.port.in.RecentViewsQuery;
import com.eypasoft.euframe.recommendation.history.application.port.out.ViewHistoryPort;
import com.eypasoft.euframe.recommendation.history.application.query.ViewHistoryView;
import com.eypasoft.euframe.recommendation.history.domain.HistoryPosition;
import com.eypasoft.euframe.recommendation.history.domain.ViewedArticle;
import com.eypasoft.euframe.recommendation.privacy.application.port.in.ManagePrivacySettingUseCase;
import com.eypasoft.euframe.recommendation.shared.application.port.out.RecommendationCachePort;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 浏览历史。「今天」取自 {@link BusinessClock}（业务时区），打开天数按业务日计，
 * 与浏览计数去重、签到是同一套日界线。
 *
 * <p>删一条、清空都会作废他已排好的推荐：画像是由这些历史现算的，留着旧会话，清掉的历史还在影响推荐。
 * 新记一条不作废——一次浏览只让画像微调，不值得打断他正在翻的那一串。</p>
 */
@Service
public class ViewHistoryService implements ManageViewHistoryUseCase, RecentViewsQuery, CoViewQuery {

    /** 保留期外的行每批删这么多，删到不满一批为止；每批单独提交，不拉长事务。 */
    static final int PURGE_BATCH = 5_000;
    /** 共现统计时每部种子最多展开最近这么多位看客：热门作品的成本才有上限。 */
    static final int CO_VIEWERS_PER_SEED = 500;
    /** 共现统计时每位样本看客最多展开最近看过的这么多部作品：活跃读者的历史展开才有上限。 */
    static final int CO_VIEWS_PER_VIEWER = 200;

    private final ViewHistoryPort history;
    private final ManagePrivacySettingUseCase privacy;
    private final ContentFeatureQuery contentFeatures;
    private final ListContentByIdsUseCase contentCards;
    private final RecommendationCachePort recommendations;
    private final BusinessClock clock;
    private final ScheduledTaskRunner taskLock;
    private final Duration retention;

    public ViewHistoryService(ViewHistoryPort history,
                              ManagePrivacySettingUseCase privacy,
                              ContentFeatureQuery contentFeatures,
                              ListContentByIdsUseCase contentCards,
                              RecommendationCachePort recommendations,
                              BusinessClock clock,
                              ScheduledTaskRunner taskLock,
                              @Value("${app.recommendation.history-retention-days:180}") int retentionDays) {
        if (retentionDays < 1) throw new IllegalArgumentException("app.recommendation.history-retention-days 必须为正数");
        this.history = history;
        this.privacy = privacy;
        this.contentFeatures = contentFeatures;
        this.contentCards = contentCards;
        this.recommendations = recommendations;
        this.clock = clock;
        this.taskLock = taskLock;
        this.retention = Duration.ofDays(retentionDays);
    }

    @Override
    @Transactional
    public boolean record(long userId, long articleId, ContentRating viewerRating) {
        if (articleId <= 0 || !privacy.settingOf(userId).historyEnabled()) return false;
        // 上报来自客户端：只记他看得到的作品，不能让一个请求往历史里塞一部他打不开的作品
        if (contentFeatures.features(List.of(articleId), viewerRating).isEmpty()) return false;
        history.upsert(userId, articleId, clock.now(), clock.startOfDay(clock.today()));
        return true;
    }

    @Override
    @Transactional(readOnly = true)
    public ViewHistoryView.Page page(long userId, String cursor, int size, ContentRating viewerRating,
                                     ArticleType type, String keyword) {
        int pageSize = PageSizePolicy.PUBLIC.resolve(size);
        HistoryPosition after = cursor == null || cursor.isBlank() ? null : HistoryPosition.fromCursor(cursor);
        String normalizedKeyword = SearchKeywords.normalize(keyword);
        List<ViewedArticle> rows = history.findRecent(userId, after, pageSize + 1, type, normalizedKeyword);
        boolean hasMore = rows.size() > pageSize;
        List<ViewedArticle> page = hasMore ? rows.subList(0, pageSize) : rows;

        Map<Long, ContentFeedView.Item> cards = new HashMap<>();
        contentCards.listVisible(page.stream().map(ViewedArticle::articleId).toList(), viewerRating)
                .forEach(card -> cards.put(Long.parseLong(card.id()), card));
        List<ViewHistoryView.Entry> entries = page.stream()
                .filter(row -> cards.containsKey(row.articleId()))
                .map(row -> new ViewHistoryView.Entry(row.lastViewedAt(), cards.get(row.articleId())))
                .toList();
        // 游标取这一页最后一行（不是最后一张可见的卡）：看不到的行也要被翻过去
        return new ViewHistoryView.Page(entries, hasMore ? page.getLast().position().toCursor() : null, hasMore, !page.isEmpty());
    }

    @Override
    @Transactional
    public void remove(long userId, long articleId) {
        if (history.delete(userId, articleId)) recommendations.evict(userId);
    }

    @Override
    @Transactional
    public int clear(long userId) {
        int removed = history.deleteAll(userId);
        if (removed > 0) recommendations.evict(userId);
        return removed;
    }

    @Override
    @Transactional(readOnly = true)
    public List<ViewedArticle> recentViews(long userId, int limit) {
        if (limit <= 0) return List.of();
        return history.findRecent(userId, null, Math.min(limit, MAX_LIMIT));
    }

    @Override
    @Transactional(readOnly = true)
    public List<CoView> coViews(Collection<Long> seedArticleIds, long viewerId, int perSeedLimit) {
        List<Long> seeds = seedArticleIds.stream().distinct().limit(CoViewQuery.MAX_SEEDS).toList();
        if (seeds.isEmpty() || perSeedLimit <= 0) return List.of();
        return history.findCoViews(seeds, viewerId, CO_VIEWERS_PER_SEED, CO_VIEWS_PER_VIEWER,
                Math.min(perSeedLimit, CoViewQuery.MAX_PER_SEED));
    }

    /** 每天凌晨清一次保留期外的历史。多实例靠租约只跑一份；中途失败的，下一次接着删。 */
    @Scheduled(cron = "${app.recommendation.history-retention-cron:0 50 4 * * *}")
    public void purgeExpired() {
        taskLock.tryRun("recommendation:view-history-retention", Duration.ofMinutes(30), () -> {
            Instant cutoff = clock.now().minus(retention);
            int deleted;
            do {
                deleted = history.deleteViewedBefore(cutoff, PURGE_BATCH);
            } while (deleted == PURGE_BATCH);
        });
    }
}
