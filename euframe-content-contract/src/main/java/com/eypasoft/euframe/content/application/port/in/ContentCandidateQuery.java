package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.content.application.query.ContentScope;
import com.eypasoft.euframe.content.application.query.ScoredContent;
import com.eypasoft.euframe.content.application.query.TitleMatch;
import com.eypasoft.euframe.content.domain.model.ContentRating;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 推荐的候选召回。每一路只给作品 id 和本路的分数，分数只在同一路内部可比；
 * 结果全部是查看者看得到的作品（公开发布、未删除、不超过 viewerRating），按分数从高到低。
 */
public interface ContentCandidateQuery {

    /** 每一路单次最多返回的条数；超出按此截断。 */
    int MAX_LIMIT = 500;
    /** excludedIds、authorIds 各自最多取前这么多个。 */
    int MAX_IDS = 2000;
    /** 标题相近一次最多带这么多部种子（每部各做一次近邻查询）。 */
    int MAX_TITLE_SEEDS = 50;
    /**
     * 标题相近的门槛。开发库实测（去掉方括号标注后）：同一系列的续集、分章多在 0.43 以上（第二季对第一季 0.88），
     * 只是共用「友谊是……」这类字眼的不同作品在 0.25~0.40。
     */
    double MIN_TITLE_SIMILARITY = 0.4;

    /**
     * 按兴趣标签召回：分数 = 作品命中的标签权重之和 ÷ √作品标签数。
     * 除以标签数的平方根是余弦相似度在作品一侧的归一化，免得标签贴得多的作品靠数量占便宜。
     *
     * @param excludedIds 用户明确拒绝的作品；浏览和正向互动不属于硬排除条件
     */
    default List<ScoredContent> matchingTags(Map<Long, Double> tagWeights, ContentRating viewerRating,
                                     Collection<Long> excludedIds, int limit) {
        return matchingTags(tagWeights, viewerRating, excludedIds, limit, ContentScope.ALL);
    }

    List<ScoredContent> matchingTags(Map<Long, Double> tagWeights, ContentRating viewerRating,
                                     Collection<Long> excludedIds, int limit, ContentScope scope);

    /** 热度前列，与首页热度排序同一口径（随时间衰减的互动分）。 */
    default List<ScoredContent> trending(ContentRating viewerRating, int limit) {
        return trending(viewerRating, limit, ContentScope.ALL);
    }

    List<ScoredContent> trending(ContentRating viewerRating, int limit, ContentScope scope);

    /** 在完整可见目录内按种子取探索候选，使历史和低热度作品也有进入推荐的机会。 */
    List<ScoredContent> discover(ContentRating viewerRating, Collection<Long> excludedIds,
                                 long seed, int limit, ContentScope scope);

    /** since 以来发布的作品，越新越靠前；分数是发布时刻的秒数。 */
    default List<ScoredContent> publishedSince(Instant since, ContentRating viewerRating, int limit) {
        return publishedSince(since, viewerRating, limit, ContentScope.ALL);
    }

    List<ScoredContent> publishedSince(Instant since, ContentRating viewerRating, int limit, ContentScope scope);

    /** 这些作者 since 以来发布的作品，越新越靠前；分数是发布时刻的秒数。 */
    default List<ScoredContent> publishedByAuthorsSince(Collection<Long> authorIds, Instant since,
                                                ContentRating viewerRating, int limit) {
        return publishedByAuthorsSince(authorIds, since, viewerRating, limit, ContentScope.ALL);
    }

    List<ScoredContent> publishedByAuthorsSince(Collection<Long> authorIds, Instant since,
                                                ContentRating viewerRating, int limit, ContentScope scope);

    /**
     * 标题与这些作品相近的作品，多半是同一系列：续集、新一话、同名作品的更新——还没什么人看过的新作，
     * 协同过滤够不着，靠它。按字符三元组相似度比，比之前先去掉标题里的方括号标注（老站标题前的
     * 「【25.12.31/熟/双端/视觉小说】」这类日期、平台、分组），否则毫不相干的两部只因标注相同就显得相近。
     *
     * <p>每部种子各取最相近的 perSeedLimit 部，不到 {@link #MIN_TITLE_SIMILARITY} 的不要；种子本身看不看得到都行
     * （只用它的标题），结果只含查看者看得到的作品，不含种子与 excludedIds。</p>
     *
     * @param excludedIds 用户明确拒绝的作品
     */
    default List<TitleMatch> similarTitles(Collection<Long> seedArticleIds, ContentRating viewerRating,
                                   Collection<Long> excludedIds, int perSeedLimit) {
        return similarTitles(seedArticleIds, viewerRating, excludedIds, perSeedLimit, ContentScope.ALL);
    }

    List<TitleMatch> similarTitles(Collection<Long> seedArticleIds, ContentRating viewerRating,
                                   Collection<Long> excludedIds, int perSeedLimit, ContentScope scope);
}
