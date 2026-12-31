package com.eypasoft.euframe.recommendation.engine.application;

import com.eypasoft.euframe.common.concurrent.ParallelReads;
import com.eypasoft.euframe.content.api.query.ContentScope;
import com.eypasoft.euframe.content.api.ContentFeatureQuery;
import com.eypasoft.euframe.content.api.query.ContentFeatures;
import com.eypasoft.euframe.content.api.query.TagStatistics;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.recommendation.engine.domain.CandidatePool;
import com.eypasoft.euframe.recommendation.engine.domain.CandidateRanker;
import com.eypasoft.euframe.recommendation.engine.domain.DiversityReranker;
import com.eypasoft.euframe.recommendation.engine.domain.InterestProfile;
import com.eypasoft.euframe.recommendation.engine.domain.InterestProfileBuilder;
import com.eypasoft.euframe.recommendation.engine.domain.RankedCandidate;
import com.eypasoft.euframe.recommendation.engine.domain.RankingWeights;
import com.eypasoft.euframe.recommendation.engine.domain.RecommendedArticle;
import com.eypasoft.euframe.recommendation.engine.domain.RecentViewPolicy;
import com.eypasoft.euframe.recommendation.engine.domain.UserSignals;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * 推荐流水线：信号 → 兴趣画像 → 多路召回 → 补特征 → 线性融合排序 → 多样性重排。
 *
 * <p>分两段：{@link #candidates} 查库（画像、召回、补特征），{@link #rank} 是纯计算（排序、重排）。
 * 线上两段接着跑；离线评估对同一份候选试不同的权重，只重跑后一段。</p>
 *
 * <p>补特征这一步同时是分级门禁：召回来的每一部都要在查看者的分级上限之内才拿得到特征，
 * 拿不到的直接出局——协同过滤那一路的候选来自互动统计，就靠这一步挡住。</p>
 *
 * <p>只做计算和只读查询，不碰会话与曝光存储：离线评估直接喂构造好的信号跑它。</p>
 */
@Component
public class RecommendationPipeline {
    private final ContentFeatureQuery contentFeatures;
    private final CandidateRecall recall;
    private final Executor executor;
    private final InterestProfileBuilder profiles = new InterestProfileBuilder();
    private final CandidateRanker ranker = new CandidateRanker();
    private final DiversityReranker reranker = new DiversityReranker();

    public RecommendationPipeline(ContentFeatureQuery contentFeatures, CandidateRecall recall) {
        this(contentFeatures, recall, Runnable::run);
    }

    @Autowired
    public RecommendationPipeline(ContentFeatureQuery contentFeatures, CandidateRecall recall,
                                  @Qualifier(RecommendationReadExecutorConfig.BEAN_NAME) Executor executor) {
        this.contentFeatures = contentFeatures;
        this.recall = recall;
        this.executor = Objects.requireNonNull(executor, "executor");
    }

    /**
     * 召回与补特征的结果。目录抽样由种子决定，融合权重和近期曝光在排序阶段应用。
     *
     * @param features 候选里查看者看得到、也该推给他的那些（自己的作品、说过不想看的作者的作品已去掉）
     */
    public record Candidates(InterestProfile profile, CandidatePool pool, Map<Long, ContentFeatures> features,
                             Map<Long, Double> recentViewMultipliers, Set<Long> familiarArticleIds) {
        public Candidates {
            features = Map.copyOf(features);
            recentViewMultipliers = Map.copyOf(recentViewMultipliers);
            familiarArticleIds = Set.copyOf(familiarArticleIds);
        }
    }

    /**
     * @param seed            会话种子：决定随机抖动，同一种子、同样的输入排出同一串
     * @param recentlyExposed 近期给他看过的作品（降权）
     * @return 排好的作品与各自的推荐理由，至多 limit 部
     */
    public List<RecommendedArticle> recommend(UserSignals signals, ContentRating rating, long seed,
                                              Set<Long> recentlyExposed, int limit, Instant now, RankingWeights weights) {
        return recommend(signals, rating, seed, recentlyExposed, limit, now, weights, ContentScope.ALL);
    }

    public List<RecommendedArticle> recommend(UserSignals signals, ContentRating rating, long seed,
                                              Set<Long> recentlyExposed, int limit, Instant now, RankingWeights weights, ContentScope scope) {
        return rank(candidates(signals, rating, now, scope, seed), seed, recentlyExposed, limit, weights);
    }

    public Candidates candidates(UserSignals signals, ContentRating rating, Instant now) {
        return candidates(signals, rating, now, ContentScope.ALL);
    }

    public Candidates candidates(UserSignals signals, ContentRating rating, Instant now, ContentScope scope) {
        return candidates(signals, rating, now, scope, 1);
    }

    public Candidates candidates(UserSignals signals, ContentRating rating, Instant now, ContentScope scope, long seed) {
        CompletableFuture<Map<Long, ContentFeatures>> engagedFuture =
                ParallelReads.supply(() -> contentFeatures.features(signals.touchedArticleIds(), rating), executor);
        CompletableFuture<TagStatistics> statisticsFuture =
                ParallelReads.supply(contentFeatures::tagStatistics, executor);
        ParallelReads.awaitAll(engagedFuture, statisticsFuture);

        Map<Long, ContentFeatures> engaged = engagedFuture.join();
        InterestProfile profile = profiles.build(signals, engaged, statisticsFuture.join(), now);
        CandidatePool pool = recall.recall(signals, profile, rating, now, scope, seed);
        if (pool.isEmpty()) return new Candidates(profile, pool, Map.of(), Map.of(), Set.of());

        Map<Long, ContentFeatures> features = new HashMap<>(contentFeatures.features(pool.articleIds(), rating, scope));
        // 自己发的作品不推给自己；说过不想看的作者，他的作品整部不推
        features.values().removeIf(work -> work.authorId() == signals.userId()
                || signals.feedback().mutedAuthorIds().contains(work.authorId()));
        return new Candidates(profile, pool, features, RecentViewPolicy.multipliers(signals.interactions(), now), signals.touchedArticleIds());
    }

    public List<RecommendedArticle> rank(Candidates candidates, long seed, Set<Long> recentlyExposed, int limit,
                                         RankingWeights weights) {
        List<RankedCandidate> ranked = ranker.rank(candidates.pool(), candidates.features(), candidates.profile(),
                recentlyExposed, candidates.recentViewMultipliers(), candidates.familiarArticleIds(), seed, weights);
        return reranker.rerank(ranked, limit).stream().map(RankedCandidate::toRecommendation).toList();
    }
}
