package com.eypasoft.euframe.recommendation.engine.domain;

import com.eypasoft.euframe.content.application.query.ContentFeatures;
import com.eypasoft.euframe.content.application.query.TagStatistics;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.recommendation.feedback.domain.NegativeFeedback;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class InterestProfileBuilderTest {
    private static final Instant NOW = Instant.parse("2026-09-25T00:00:00Z");
    /** 全站 1000 部；「搬运」出现在 450 部上，「暮光」80 部，「治愈」40 部，「孤例」只有 2 部 */
    private static final long REPOST = 1, PONY = 2, HEALING = 3, ONE_OFF = 4;
    private static final TagStatistics STATISTICS = new TagStatistics(1000,
            Map.of(REPOST, 450, PONY, 80, HEALING, 40, ONE_OFF, 2));

    private final InterestProfileBuilder builder = new InterestProfileBuilder();

    @Test
    void keepsTagsTheUserFavoursFarMoreThanTheSiteAndDropsOnesEveryoneHas() {
        // 他赞过的 4 部里 2 部是搬运——和全站 45% 差不多，说明不了他爱看搬运；暮光 4 部全有，远超全站 8%
        Map<Long, ContentFeatures> works = Map.of(
                11L, work(11, 100, ArticleType.VIDEO, REPOST, PONY),
                12L, work(12, 100, ArticleType.VIDEO, REPOST, PONY, HEALING),
                13L, work(13, 101, ArticleType.MUSIC, PONY, HEALING),
                14L, work(14, 102, ArticleType.VIDEO, PONY, ONE_OFF));
        UserSignals signals = likes(11, 12, 13, 14);

        InterestProfile profile = builder.build(signals, works, STATISTICS, NOW);

        assertThat(profile.tagWeights()).containsOnlyKeys(PONY, HEALING);
        // 「暮光」的互动量更大，权重也更高
        assertThat(profile.tagWeights().get(PONY)).isGreaterThan(profile.tagWeights().get(HEALING));
    }

    @Test
    void aSingleInteractionCannotMakeAnyTagLookOverwhelming() {
        Map<Long, ContentFeatures> works = Map.of(11L, work(11, 100, ArticleType.VIDEO, PONY));

        InterestProfile one = builder.build(likes(11), works, STATISTICS, NOW);

        // 不平滑时提升度是 1 / 0.08 = 12.5；平滑后 (3 + 5×0.08) / (3 + 5) / 0.08 ≈ 5.3
        double lift = (3 + 5 * 0.08) / 8 / 0.08;
        assertThat(one.tagWeights().get(PONY)).isCloseTo(3 * Math.log(lift), within(1e-9));
    }

    @Test
    void worksTheViewerCanNoLongerSeeDoNotShapeTheProfile() {
        // 13 号超出了他现在的分级：调用方拿不到它的特征，它就不参与
        Map<Long, ContentFeatures> works = Map.of(11L, work(11, 100, ArticleType.VIDEO, PONY));

        InterestProfile profile = builder.build(likes(11, 13), works, STATISTICS, NOW);

        assertThat(profile.seedWeights()).containsOnlyKeys(11L);
        assertThat(profile.authorAffinity()).containsOnlyKeys(100L);
    }

    @Test
    void authorAndTypeSharesDescribeWhereTheInterestGoes() {
        Map<Long, ContentFeatures> works = Map.of(
                11L, work(11, 100, ArticleType.VIDEO, PONY),
                12L, work(12, 100, ArticleType.VIDEO, PONY),
                13L, work(13, 101, ArticleType.MUSIC, PONY));

        InterestProfile profile = builder.build(likes(11, 12, 13), works, STATISTICS, NOW);

        assertThat(profile.authorAffinity().get(100L)).isCloseTo(2.0 / 3, within(1e-9));
        assertThat(profile.typeShare()).containsEntry(ArticleType.MUSIC, 1.0 / 3);
        assertThat(profile.typeShare().values().stream().mapToDouble(Double::doubleValue).sum()).isCloseTo(1, within(1e-9));
    }

    @Test
    void theStrongestInteractionsBecomeCollaborativeFilteringSeeds() {
        Map<Long, ContentFeatures> works = new HashMap<>();
        List<Interaction> interactions = new ArrayList<>();
        for (long id = 1; id <= 40; id++) {
            works.put(id, work(id, 100, ArticleType.VIDEO, PONY));
            // 越早的越弱：id 1 是 40 天前，id 40 是今天
            interactions.add(Interaction.of(id, InteractionKind.LIKE, NOW.minusSeconds((40 - id) * 86_400L)));
        }
        interactions.add(Interaction.of(1, InteractionKind.FAVORITE, NOW));

        InterestProfile profile = builder.build(new UserSignals(7, interactions, Set.of()), works, STATISTICS, NOW);

        assertThat(profile.seedWeights()).hasSize(InterestProfileBuilder.MAX_SEEDS)
                // 最早的那部又被收藏了：赞 + 藏两次互动叠起来，排在种子最前
                .containsKey(1L)
                .doesNotContainKeys(2L, 3L);
    }

    @Test
    void declaredInterestsAloneAreEnoughForAColdStart() {
        UserSignals newcomer = new UserSignals(7, List.of(), Set.of(), Set.of(PONY, HEALING), NegativeFeedback.NONE);

        InterestProfile profile = builder.build(newcomer, Map.of(), STATISTICS, NOW);

        assertThat(profile.tagWeights()).containsOnly(
                Map.entry(PONY, InterestProfileBuilder.DECLARED_TAG_WEIGHT),
                Map.entry(HEALING, InterestProfileBuilder.DECLARED_TAG_WEIGHT));
        assertThat(profile.seedWeights()).isEmpty();
    }

    @Test
    void declaredInterestsKeepUpWithTheStrongestInferredTagAndAreNeverCutOff() {
        // 31 个冷门标签各在一部他又赞又藏的作品上：推断权重都远高于底线，足够把推断名额占满
        long declared = 999;
        Map<Long, Integer> frequencies = new HashMap<>();
        Map<Long, ContentFeatures> works = new HashMap<>();
        List<Interaction> interactions = new ArrayList<>();
        for (long tag = 100; tag <= 100 + InterestProfileBuilder.MAX_TAGS; tag++) {
            frequencies.put(tag, InterestProfileBuilder.MIN_DOCUMENT_FREQUENCY);
            works.put(tag, work(tag, 100, ArticleType.VIDEO, tag));
            interactions.add(Interaction.of(tag, InteractionKind.LIKE, NOW));
            interactions.add(Interaction.of(tag, InteractionKind.FAVORITE, NOW));
        }
        UserSignals signals = new UserSignals(7, interactions, Set.of(), Set.of(declared), NegativeFeedback.NONE);

        InterestProfile profile = builder.build(signals, works, new TagStatistics(100_000, frequencies), NOW);

        assertThat(profile.tagWeights()).hasSize(InterestProfileBuilder.MAX_TAGS + 1).containsKey(declared);
        double strongest = profile.tagWeights().entrySet().stream().filter(entry -> entry.getKey() != declared)
                .mapToDouble(Map.Entry::getValue).max().orElseThrow();
        assertThat(profile.tagWeights().get(declared))
                .isCloseTo(InterestProfileBuilder.DECLARED_SHARE_OF_STRONGEST * strongest, within(1e-9))
                .isGreaterThan(InterestProfileBuilder.DECLARED_TAG_WEIGHT);
    }

    @Test
    void aMutedTagIsNoInterestEvenWhenFavouredOrDeclared() {
        Map<Long, ContentFeatures> works = Map.of(
                11L, work(11, 100, ArticleType.VIDEO, PONY, HEALING),
                12L, work(12, 100, ArticleType.VIDEO, PONY, HEALING));
        UserSignals signals = new UserSignals(7, likes(11, 12).interactions(), Set.of(), Set.of(PONY, ONE_OFF),
                new NegativeFeedback(Set.of(), Set.of(), Set.of(PONY)));

        InterestProfile profile = builder.build(signals, works, STATISTICS, NOW);

        assertThat(profile.tagWeights()).containsOnlyKeys(HEALING, ONE_OFF);
        assertThat(profile.mutedTagIds()).containsExactly(PONY);
    }

    @Test
    void noVisibleInteractionsMeansNoProfile() {
        assertThat(builder.build(likes(11), Map.of(), STATISTICS, NOW)).isEqualTo(InterestProfile.EMPTY);
        assertThat(builder.build(new UserSignals(7, List.of(), Set.of()), Map.of(), STATISTICS, NOW))
                .isEqualTo(InterestProfile.EMPTY);
    }

    private static UserSignals likes(long... articleIds) {
        List<Interaction> interactions = Arrays.stream(articleIds)
                .mapToObj(id -> Interaction.of(id, InteractionKind.LIKE, NOW))
                .toList();
        return new UserSignals(7, interactions, Set.of());
    }

    private static ContentFeatures work(long id, long authorId, ArticleType type, Long... tags) {
        return new ContentFeatures(id, authorId, type, NOW, List.of(tags));
    }
}
