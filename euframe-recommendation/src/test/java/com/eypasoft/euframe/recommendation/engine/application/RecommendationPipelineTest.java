package com.eypasoft.euframe.recommendation.engine.application;

import com.eypasoft.euframe.content.application.query.ContentScope;
import com.eypasoft.euframe.content.application.port.in.ContentCandidateQuery;
import com.eypasoft.euframe.content.application.port.in.ContentFeatureQuery;
import com.eypasoft.euframe.content.application.query.ContentFeatures;
import com.eypasoft.euframe.content.application.query.ScoredContent;
import com.eypasoft.euframe.content.application.query.TagStatistics;
import com.eypasoft.euframe.content.application.query.TitleMatch;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.interaction.application.port.in.ArticleEngagementQuery;
import com.eypasoft.euframe.recommendation.engine.domain.Interaction;
import com.eypasoft.euframe.recommendation.engine.domain.InteractionKind;
import com.eypasoft.euframe.recommendation.engine.domain.RankingWeights;
import com.eypasoft.euframe.recommendation.engine.domain.RecallChannel;
import com.eypasoft.euframe.recommendation.engine.domain.RecommendationReason;
import com.eypasoft.euframe.recommendation.engine.domain.RecommendedArticle;
import com.eypasoft.euframe.recommendation.engine.domain.UserSignals;
import com.eypasoft.euframe.recommendation.feedback.domain.NegativeFeedback;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 流水线端到端（内容、互动都是内存替身）：三道门——分级、自己的作品、看过的作品——在最终结果里都守住；
 * 他的表态（选的兴趣、不感兴趣）真的改变结果；还没人互动过的新一话靠标题召回，理由指向他看过的那一话。
 */
class RecommendationPipelineTest {
    private static final long USER = 7;
    private static final Instant NOW = Instant.parse("2026-09-25T00:00:00Z");
    private static final long PONY = 1, OTHER_TAG = 2;

    /** 他赞过的 10 号；与它相似的 20 号（GENERAL）、21 号（TEEN）；他自己发的 30 号；热门 40、41 号；10 号的新一话 50 号 */
    private final Catalogue catalogue = new Catalogue()
            .work(10, 100, ContentRating.GENERAL, PONY)
            .work(20, 101, ContentRating.GENERAL, PONY)
            .work(21, 102, ContentRating.TEEN, PONY)
            .work(30, USER, ContentRating.GENERAL, PONY)
            .work(40, 103, ContentRating.GENERAL, OTHER_TAG)
            .work(41, 104, ContentRating.GENERAL, OTHER_TAG)
            .work(50, 105, ContentRating.GENERAL, OTHER_TAG);
    private final RecommendationPipeline pipeline = new RecommendationPipeline(catalogue,
            new CandidateRecall(catalogue, catalogue, (seeds, viewerId, perSeed) -> List.of()));

    @Test
    void keepsLikedWorksEligibleWhileEnforcingVisibilityAndOwnWorkRules() {
        UserSignals likedTen = new UserSignals(USER, List.of(Interaction.of(10, InteractionKind.LIKE, NOW)), Set.of());

        List<Long> general = ids(pipeline.recommend(likedTen, ContentRating.GENERAL, 1, Set.of(), 50, NOW, RankingWeights.DEFAULT));
        List<Long> teen = ids(pipeline.recommend(likedTen, ContentRating.TEEN, 1, Set.of(), 50, NOW, RankingWeights.DEFAULT));

        // 21 号经协同过滤召回，但超出 GENERAL：补特征那一步拿不到，出局
        assertThat(general).contains(10L, 20L, 40L, 41L).doesNotContain(21L, 30L);
        assertThat(teen).contains(10L, 20L, 21L).doesNotContain(30L);
        // 兴趣与协同过滤都指向 20 号：它排在只靠热度的作品前面
        assertThat(general.indexOf(20L)).isLessThan(general.indexOf(40L));
    }

    @Test
    void sectionRecommendationsFilterCollaborativeCandidatesAndKeepGlobalFeedback() {
        catalogue.type(21, ArticleType.LITERATURE).type(40, ArticleType.MUSIC);
        UserSignals signals = new UserSignals(USER, List.of(Interaction.of(10, InteractionKind.LIKE, NOW)), Set.of(),
                Set.of(), new NegativeFeedback(Set.of(), Set.of(104L), Set.of()));
        List<Long> picks = ids(pipeline.recommend(signals, ContentRating.TEEN, 1, Set.of(), 50, NOW,
                RankingWeights.DEFAULT, new ContentScope(ArticleType.VIDEO, null)));
        assertThat(picks).contains(10L, 20L, 50L).doesNotContain(21L, 40L, 41L, 30L);
    }

    @Test
    void someoneWithNoHistoryStillGetsTrendingWorks() {
        List<Long> cold = ids(pipeline.recommend(new UserSignals(USER, List.of(), Set.of()), ContentRating.GENERAL, 1,
                Set.of(), 50, NOW, RankingWeights.DEFAULT));

        assertThat(cold).containsExactlyInAnyOrder(10L, 20L, 40L, 41L);
    }

    @Test
    void whatTheViewerTurnedDownStaysOut() {
        // 不想看 20 号这部、不想看 103 号作者（热门的 40 号是他的）
        UserSignals signals = new UserSignals(USER, List.of(Interaction.of(10, InteractionKind.LIKE, NOW)), Set.of(),
                Set.of(), new NegativeFeedback(Set.of(20L), Set.of(103L), Set.of()));

        List<Long> picks = ids(pipeline.recommend(signals, ContentRating.GENERAL, 1, Set.of(), 50, NOW, RankingWeights.DEFAULT));

        assertThat(picks).contains(41L).doesNotContain(20L, 40L);
    }

    @Test
    void declaredInterestsSteerSomeoneWithoutHistory() {
        UserSignals newcomer = new UserSignals(USER, List.of(), Set.of(), Set.of(PONY), NegativeFeedback.NONE);

        List<Long> picks = ids(pipeline.recommend(newcomer, ContentRating.GENERAL, 1, Set.of(), 50, NOW, RankingWeights.DEFAULT));

        // 没选兴趣时热门的 40、41 号在前（见上一个用例）；选了「暮光」，带它的 10、20 号靠兴趣一路排到它们前面
        assertThat(picks).containsExactly(20L, 10L, 40L, 41L);
    }

    @Test
    void aNewEpisodeNobodyHasTouchedYetComesThroughItsTitle() {
        UserSignals likedTen = new UserSignals(USER, List.of(Interaction.of(10, InteractionKind.LIKE, NOW)), Set.of());

        List<RecommendedArticle> picks = pipeline.recommend(likedTen, ContentRating.GENERAL, 1, Set.of(), 50, NOW,
                RankingWeights.DEFAULT);

        // 50 号没有共同互动、标签也不对他的胃口，只有标题与他赞过的 10 号相近
        assertThat(picks).contains(new RecommendedArticle(50, new RecommendationReason(RecallChannel.TITLE, 10L)));
    }

    @Test
    void candidatesCanBeRankedAgainUnderOtherWeightsWithoutRecallingThemAgain() {
        UserSignals likedTen = new UserSignals(USER, List.of(Interaction.of(10, InteractionKind.LIKE, NOW)), Set.of());
        RecommendationPipeline.Candidates candidates = pipeline.candidates(likedTen, ContentRating.GENERAL, NOW);

        assertThat(pipeline.rank(candidates, 1, Set.of(), 50, RankingWeights.DEFAULT))
                .isEqualTo(pipeline.recommend(likedTen, ContentRating.GENERAL, 1, Set.of(), 50, NOW, RankingWeights.DEFAULT));
        // 只看热度：热门的 40 号排到最前
        assertThat(ids(pipeline.rank(candidates, 1, Set.of(), 50, new RankingWeights(0, 0, 0, 0, 1, 0, 0, 0))).getFirst())
                .isEqualTo(40L);
    }

    private static List<Long> ids(List<RecommendedArticle> recommended) {
        return recommended.stream().map(RecommendedArticle::articleId).toList();
    }

    /** 同时扮演内容与互动两个模块：按分级给特征与候选，按固定的共现表给协同过滤。 */
    private static final class Catalogue implements ContentFeatureQuery, ContentCandidateQuery, ArticleEngagementQuery {
        private final Map<Long, ContentFeatures> works = new HashMap<>();
        private final Map<Long, ContentRating> ratings = new HashMap<>();

        Catalogue work(long id, long authorId, ContentRating rating, long tagId) {
            works.put(id, new ContentFeatures(id, authorId, ArticleType.VIDEO, NOW, List.of(tagId)));
            ratings.put(id, rating);
            return this;
        }

        Catalogue type(long id, ArticleType type) {
            ContentFeatures work = works.get(id);
            works.put(id, new ContentFeatures(id, work.authorId(), type, work.publishedAt(), work.tagIds()));
            return this;
        }

        private boolean visible(long id, ContentRating viewerRating) {
            return works.containsKey(id) && viewerRating.allows(ratings.get(id));
        }

        @Override
        public Map<Long, ContentFeatures> features(Collection<Long> ids, ContentRating rating, ContentScope scope) {
            Map<Long, ContentFeatures> found = features(ids, rating);
            if (scope.type() != null) found.values().removeIf(work -> work.type() != scope.type());
            return found;
        }

        @Override
        public Map<Long, ContentFeatures> features(Collection<Long> articleIds, ContentRating viewerRating) {
            Map<Long, ContentFeatures> found = new HashMap<>();
            articleIds.stream().filter(id -> visible(id, viewerRating)).forEach(id -> found.put(id, works.get(id)));
            return found;
        }

        @Override
        public TagStatistics tagStatistics() {
            return new TagStatistics(100, Map.of(PONY, 5, OTHER_TAG, 50));
        }

        @Override
        public Map<Long, String> bareTitles(Collection<Long> articleIds, ContentRating viewerRating) {
            return Map.of();
        }

        /** 50 号的标题与 10 号相近（同一系列的新一话） */
        @Override
        public List<TitleMatch> similarTitles(Collection<Long> seedArticleIds, ContentRating viewerRating,
                                              Collection<Long> excludedIds, int perSeedLimit, ContentScope scope) {
            return seedArticleIds.contains(10L) && visible(50, viewerRating) && !excludedIds.contains(50L)
                    ? List.of(new TitleMatch(10, 50, 0.8))
                    : List.of();
        }

        @Override
        public List<ScoredContent> matchingTags(Map<Long, Double> tagWeights, ContentRating viewerRating,
                                                Collection<Long> excludedIds, int limit, ContentScope scope) {
            return works.values().stream()
                    .filter(work -> visible(work.articleId(), viewerRating) && !excludedIds.contains(work.articleId()))
                    .filter(work -> work.tagIds().stream().anyMatch(tagWeights::containsKey))
                    .map(work -> new ScoredContent(work.articleId(), 1.0))
                    .toList();
        }

        @Override
        public List<ScoredContent> trending(ContentRating viewerRating, int limit, ContentScope scope) {
            return List.of(new ScoredContent(40, 9), new ScoredContent(41, 8), new ScoredContent(10, 7),
                    new ScoredContent(20, 6));
        }

        @Override
        public List<ScoredContent> discover(ContentRating viewerRating, Collection<Long> excludedIds,
                                            long seed, int limit, ContentScope scope) {
            return List.of();
        }

        @Override
        public List<ScoredContent> publishedSince(Instant since, ContentRating viewerRating, int limit, ContentScope scope) {
            return List.of();
        }

        @Override
        public List<ScoredContent> publishedByAuthorsSince(Collection<Long> authorIds, Instant since,
                                                           ContentRating viewerRating, int limit, ContentScope scope) {
            return List.of();
        }

        @Override
        public List<Engagement> recentEngagements(long userId, int limit) {
            return List.of();
        }

        /** 赞过 10 号的人也赞了 20 号、21 号（不经可见性过滤：协同过滤的原料本来就不分级） */
        @Override
        public List<CoEngagement> coEngagements(Collection<Long> seedArticleIds, long viewerId, int perSeedLimit) {
            return seedArticleIds.contains(10L)
                    ? List.of(new CoEngagement(10, 20, 3, 4, 4), new CoEngagement(10, 21, 3, 4, 4))
                    : List.of();
        }
    }
}
