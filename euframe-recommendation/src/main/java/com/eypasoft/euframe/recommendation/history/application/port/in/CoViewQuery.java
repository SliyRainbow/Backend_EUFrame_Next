package com.eypasoft.euframe.recommendation.history.application.port.in;

import java.util.Collection;
import java.util.List;

/** 「看过这部的人还看了」：浏览历史上的共现统计，给推荐的物品协同过滤用。 */
public interface CoViewQuery {

    /** 种子作品单次最多这么多部。 */
    int MAX_SEEDS = 100;
    /** 每部种子最多返回的共现作品数。 */
    int MAX_PER_SEED = 200;

    /**
     * 每部种子作品：看过它的人（不含 viewerId 本人）还看过哪些作品、各有多少人，按人数从多到少取前 perSeedLimit 部。
     * viewerId 给 0 表示不排除任何人（详情页「相关推荐」，与查看者无关）。
     */
    List<CoView> coViews(Collection<Long> seedArticleIds, long viewerId, int perSeedLimit);

    /**
     * @param sharedViewers  两部都看过的人数
     * @param seedViewers    看过种子作品的人数
     * @param articleViewers 看过这部作品的人数
     */
    record CoView(long seedArticleId, long articleId, int sharedViewers, int seedViewers, int articleViewers) { }
}
