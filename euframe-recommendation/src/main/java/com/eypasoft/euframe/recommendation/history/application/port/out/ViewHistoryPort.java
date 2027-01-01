package com.eypasoft.euframe.recommendation.history.application.port.out;

import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.recommendation.history.application.port.in.CoViewQuery.CoView;
import com.eypasoft.euframe.recommendation.history.domain.HistoryPosition;
import com.eypasoft.euframe.recommendation.history.domain.ViewedArticle;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

public interface ViewHistoryPort {

    /**
     * 有就刷新时间，没有就新建。上次浏览早于 startOfToday（业务时区的今天零点）时，打开天数 + 1。
     */
    void upsert(long userId, long articleId, Instant viewedAt, Instant startOfToday);

    /** after 之后（更早）的 limit 条，按 (最近浏览时间, 作品 id) 倒序；after 为 null 从最新一条开始。 */
    default List<ViewedArticle> findRecent(long userId, HistoryPosition after, int limit) {
        return findRecent(userId, after, limit, null, null);
    }

    /** after 之后（更早）的 limit 条，按 (最近浏览时间, 作品 id) 倒序，可选按作品类型与标题关键字过滤。 */
    List<ViewedArticle> findRecent(long userId, HistoryPosition after, int limit, ArticleType type, String keyword);

    boolean delete(long userId, long articleId);

    int deleteAll(long userId);

    /** 最近一次浏览早于 cutoff 的行，一次最多删 batchSize 条；返回删掉的条数。 */
    int deleteViewedBefore(Instant cutoff, int batchSize);

    /**
     * 共现统计。每部种子只取最近看过它的 viewersPerSeed 个人，去重后每人最多展开最近看过的 viewsPerViewer 部作品，
     * 候选作品热度也按最近 viewersPerSeed 位非本人看客计，热门作品与活跃用户的扫描成本都有上限。
     */
    List<CoView> findCoViews(Collection<Long> seedArticleIds, long viewerId,
                             int viewersPerSeed, int viewsPerViewer, int perSeedLimit);
}
