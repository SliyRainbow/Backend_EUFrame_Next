package com.eypasoft.euframe.recommendation.engine.domain;

import com.eypasoft.euframe.content.application.query.ContentFeatures;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;

class CandidateRankerTest {
    private static final Instant NOW = Instant.parse("2026-09-25T00:00:00Z");
    private static final RankingWeights WEIGHTS = RankingWeights.DEFAULT;

    private final CandidateRanker ranker = new CandidateRanker();

    @Test
    void worksRecalledByMoreChannelsRankHigher() {
        CandidatePool pool = new CandidatePool();
        pool.add(RecallChannel.INTEREST, 1, 5.0);
        pool.add(RecallChannel.INTEREST, 2, 5.0);
        pool.add(RecallChannel.SIMILAR, 2, 0.4);

        assertThat(ids(rankStable(pool, features(1, 2), InterestProfile.EMPTY, Set.of()))).containsExactly(2L, 1L);
    }

    @Test
    void channelsAreComparedByRankNotByTheirRawScales() {
        // 热度的原始分是一百多，标签匹配只有个位数：按原始分相加，热度会压过一切
        CandidatePool pool = new CandidatePool();
        pool.add(RecallChannel.TRENDING, 1, 160.0);
        pool.add(RecallChannel.TRENDING, 2, 150.0);
        pool.add(RecallChannel.INTEREST, 3, 2.0);
        pool.add(RecallChannel.INTEREST, 4, 1.0);

        List<Long> ranked = ids(rankStable(pool, features(1, 2, 3, 4), InterestProfile.EMPTY, Set.of()));

        // 各路先换成本路百分位（第一名 1、第二名 0.5）再加权：兴趣 0.35 × 1 > 热度 0.15 × 1，
        // 兴趣的第二名（原始分 1）也排在热度的第二名（原始分 150）前面
        assertThat(ranked.getFirst()).isEqualTo(3L);
        assertThat(ranked.indexOf(4L)).isLessThan(ranked.indexOf(2L));
    }

    @Test
    void recentlyShownWorksAreDemotedButKept() {
        CandidatePool pool = new CandidatePool();
        pool.add(RecallChannel.INTEREST, 1, 3.0);
        pool.add(RecallChannel.INTEREST, 2, 2.0);

        assertThat(ids(rankStable(pool, features(1, 2), InterestProfile.EMPTY, Set.of(1L)))).containsExactly(2L, 1L);
    }

    @Test
    void recentlyViewedWorksAreDemotedWithoutRemovingThem() {
        CandidatePool pool = new CandidatePool();
        pool.add(RecallChannel.INTEREST, 1, 3);
        pool.add(RecallChannel.INTEREST, 2, 2);
        var ranked = ranker.rank(pool, features(1, 2), InterestProfile.EMPTY, Set.of(), Map.of(1L, 0.45), 1, WEIGHTS);
        assertThat(ids(ranked)).containsExactly(2L, 1L);
    }

    @Test
    void worksCarryingAMutedTagSinkBelowEverythingElseButStayAsFiller() {
        // 1 号在兴趣一路排第一，但挂着他不想看的标签 77：× 0.1 之后连只有新作一路的 3 号都比不过
        CandidatePool pool = new CandidatePool();
        pool.add(RecallChannel.INTEREST, 1, 9.0);
        pool.add(RecallChannel.INTEREST, 2, 1.0);
        pool.add(RecallChannel.FRESH, 3, 1.0);
        Map<Long, ContentFeatures> works = features(2, 3);
        works.put(1L, new ContentFeatures(1, 1001, ArticleType.VIDEO, NOW, List.of(5L, 77L)));
        InterestProfile mutesTag77 = new InterestProfile(Map.of(), Map.of(), Map.of(), Map.of(), Set.of(77L));

        assertThat(ids(rankStable(pool, works, mutesTag77, Set.of()))).containsExactly(2L, 3L, 1L);
    }

    @Test
    void candidatesTheViewerCannotSeeAreDropped() {
        CandidatePool pool = new CandidatePool();
        pool.add(RecallChannel.SIMILAR, 1, 3.0);
        pool.add(RecallChannel.SIMILAR, 2, 2.0);

        // 2 号超出分级：补特征时拿不到，就不该出现在结果里
        assertThat(ids(rankStable(pool, features(1), InterestProfile.EMPTY, Set.of()))).containsExactly(1L);
    }

    @Test
    void preferredAuthorsAndTypesLiftOtherwiseEqualCandidates() {
        CandidatePool pool = new CandidatePool();
        pool.add(RecallChannel.TRENDING, 1, 100.0);
        pool.add(RecallChannel.TRENDING, 2, 100.0);
        Map<Long, ContentFeatures> works = Map.of(
                1L, new ContentFeatures(1, 500, ArticleType.VIDEO, NOW, List.of()),
                2L, new ContentFeatures(2, 600, ArticleType.MUSIC, NOW, List.of()));
        // 同分时 id 大的在本路排前（2 号百分位 1、1 号 0.5）；他偏爱 500 号作者和视频，1 号反超
        InterestProfile likesVideosBy500 = new InterestProfile(
                Map.of(), Map.of(500L, 0.8), Map.of(ArticleType.VIDEO, 0.9, ArticleType.MUSIC, 0.1), Map.of(), Set.of());

        assertThat(ids(rankStable(pool, works, likesVideosBy500, Set.of()))).containsExactly(1L, 2L);
    }

    @Test
    void onlyProfileFreeCandidatesCountAsExploration() {
        CandidatePool pool = new CandidatePool();
        pool.add(RecallChannel.TRENDING, 1, 100.0);
        pool.add(RecallChannel.FRESH, 1, 50.0);
        pool.add(RecallChannel.TRENDING, 2, 90.0);
        pool.add(RecallChannel.INTEREST, 2, 1.0);

        Map<Long, Boolean> exploration = new HashMap<>();
        rankStable(pool, features(1, 2), InterestProfile.EMPTY, Set.of())
                .forEach(candidate -> exploration.put(candidate.articleId(), candidate.exploration()));
        assertThat(exploration).containsEntry(1L, true).containsEntry(2L, false);
    }

    @Test
    void theReasonIsTheChannelThatContributedMostExceptThatFollowingAlwaysComesFirst() {
        CandidatePool pool = new CandidatePool();
        // 1 号：兴趣 0.35 × 1 压过标题相近 0.15 × 1；佐证是作品带着的兴趣标签里画像权重最高的 6 号
        pool.add(RecallChannel.INTEREST, 1, 2.0);
        pool.add(RecallChannel.TITLE, 1, new AnchoredScore(0.5, 900));
        // 2 号：相似 0.30 × 1 压过兴趣第二名 0.35 × 0.5；佐证是锚点
        pool.add(RecallChannel.INTEREST, 2, 1.0);
        pool.add(RecallChannel.SIMILAR, 2, new AnchoredScore(0.8, 901));
        // 3 号：关注的人发的，热度分再高也先说关注
        pool.add(RecallChannel.FOLLOWING, 3, 1.0);
        pool.add(RecallChannel.TRENDING, 3, 100.0);
        // 4 号：只有新作一路
        pool.add(RecallChannel.FRESH, 4, 1.0);
        Map<Long, ContentFeatures> works = features(3, 4);
        works.put(1L, new ContentFeatures(1, 1001, ArticleType.VIDEO, NOW, List.of(5L, 6L, 7L)));
        works.put(2L, new ContentFeatures(2, 1002, ArticleType.VIDEO, NOW, List.of(5L)));
        InterestProfile profile = new InterestProfile(Map.of(5L, 1.0, 6L, 3.0), Map.of(), Map.of(), Map.of(), Set.of());

        Map<Long, RecommendationReason> reasons = new HashMap<>();
        rankStable(pool, works, profile, Set.of()).forEach(candidate -> reasons.put(candidate.articleId(), candidate.reason()));

        assertThat(reasons)
                .containsEntry(1L, new RecommendationReason(RecallChannel.INTEREST, 6L))
                .containsEntry(2L, new RecommendationReason(RecallChannel.SIMILAR, 901L))
                .containsEntry(3L, new RecommendationReason(RecallChannel.FOLLOWING, null))
                .containsEntry(4L, new RecommendationReason(RecallChannel.FRESH, null));
    }

    @Test
    void theSeedShufflesNearTiesDeterministically() {
        CandidatePool pool = new CandidatePool();
        LongStream.rangeClosed(1, 50).forEach(id -> pool.add(RecallChannel.INTEREST, id, 1.0));
        Map<Long, ContentFeatures> works = features(LongStream.rangeClosed(1, 50).toArray());

        List<Long> first = ids(ranker.rank(pool, works, InterestProfile.EMPTY, Set.of(), 42, WEIGHTS));
        assertThat(ids(ranker.rank(pool, works, InterestProfile.EMPTY, Set.of(), 42, WEIGHTS))).isEqualTo(first);
        assertThat(ids(ranker.rank(pool, works, InterestProfile.EMPTY, Set.of(), 7, WEIGHTS))).isNotEqualTo(first);
        assertThat(CandidateRanker.uniform(42, 1)).isBetween(0.0, 1.0);
    }

    /** 抖动只有 ±10%：这些用例里分差都远大于它，种子不影响结论；固定种子让结果可复现。 */
    private List<RankedCandidate> rankStable(CandidatePool pool, Map<Long, ContentFeatures> works,
                                             InterestProfile profile, Set<Long> exposed) {
        return ranker.rank(pool, works, profile, exposed, 1, WEIGHTS);
    }

    private static Map<Long, ContentFeatures> features(long... ids) {
        Map<Long, ContentFeatures> works = new HashMap<>();
        for (long id : ids) works.put(id, new ContentFeatures(id, 1000 + id, ArticleType.VIDEO, NOW, List.of()));
        return works;
    }

    private static List<Long> ids(List<RankedCandidate> ranked) {
        return ranked.stream().map(RankedCandidate::articleId).toList();
    }
}
