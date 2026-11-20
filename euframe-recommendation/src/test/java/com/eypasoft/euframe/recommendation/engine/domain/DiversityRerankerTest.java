package com.eypasoft.euframe.recommendation.engine.domain;

import com.eypasoft.euframe.content.domain.model.ArticleType;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DiversityRerankerTest {
    private final DiversityReranker reranker = new DiversityReranker();

    @Test
    void theSameAuthorAppearsAtMostOnceInAnyFourConsecutiveSlots() {
        List<RankedCandidate> ranked = List.of(
                video(1, 100, 0.9), video(2, 100, 0.8), video(3, 101, 0.7),
                music(4, 102, 0.6), music(5, 103, 0.5), music(6, 104, 0.4));

        // 作者 100 的第二部（2 号）要等到第 5 位（下标 4）
        assertThat(rerank(ranked, 6)).containsExactly(1L, 3L, 4L, 5L, 2L, 6L);
    }

    @Test
    void fiveOfTheSameTypeInARowAreBrokenUp() {
        List<RankedCandidate> ranked = new ArrayList<>();
        for (long id = 1; id <= 6; id++) ranked.add(video(id, 100 + id, 1.0 - id * 0.01));
        ranked.add(music(7, 200, 0.1));

        assertThat(rerank(ranked, 7)).containsExactly(1L, 2L, 3L, 4L, 7L, 5L, 6L);
    }

    @Test
    void everySixthSlotGoesToAnExplorationCandidate() {
        List<RankedCandidate> ranked = new ArrayList<>();
        for (long id = 1; id <= 8; id++) ranked.add(candidate(id, 100 + id, id % 2 == 0 ? ArticleType.VIDEO : ArticleType.MUSIC, 1.0 - id * 0.01, false));
        ranked.add(candidate(9, 300, ArticleType.GAME, 0.05, true));

        List<Long> reranked = rerank(ranked, 9);

        // 画像之外的 9 号分最低，也拿到第 6 位
        assertThat(reranked.get(5)).isEqualTo(9L);
        assertThat(reranked.subList(0, 5)).containsExactly(1L, 2L, 3L, 4L, 5L);
    }

    @Test
    void relaxesTheRulesRatherThanDroppingCandidates() {
        // 全是同一位作者的视频：规则一条也满足不了，照分数顺序给出全部
        List<RankedCandidate> ranked = List.of(video(1, 100, 0.9), video(2, 100, 0.8), video(3, 100, 0.7));

        assertThat(rerank(ranked, 10)).containsExactly(1L, 2L, 3L);
        assertThat(rerank(ranked, 2)).containsExactly(1L, 2L);
        assertThat(rerank(List.of(), 5)).isEmpty();
    }

    @Test
    void aSingleSectionStillSpreadsAuthorsAfterTheFourthItem() {
        List<RankedCandidate> ranked = List.of(video(1, 1, .9), video(2, 2, .8), video(3, 3, .7),
                video(4, 4, .6), video(5, 4, .5), video(6, 1, .4), video(7, 2, .3), video(8, 3, .2));

        assertThat(rerank(ranked, 8)).containsExactly(1L, 2L, 3L, 4L, 6L, 7L, 8L, 5L);
    }

    @Test
    void theReasonTravelsWithTheCandidate() {
        RankedCandidate followed = new RankedCandidate(1, 100, ArticleType.VIDEO, 0.9, false,
                new RecommendationReason(RecallChannel.FOLLOWING, null));

        assertThat(reranker.rerank(List.of(followed), 1)).containsExactly(followed);
    }

    @Test
    void aLowScoreCatalogueCandidateReceivesAnExplorationSlot() {
        List<RankedCandidate> ranked = new ArrayList<>();
        for (long id = 1; id <= 8; id++) ranked.add(video(id, 100 + id, 1 - id * 0.01));
        ranked.add(new RankedCandidate(99, 999, ArticleType.VIDEO, 0.001, false, 0.9,
                new RecommendationReason(RecallChannel.DISCOVERY, null)));
        assertThat(rerank(ranked, 9).get(5)).isEqualTo(99L);
        assertThat(rerank(ranked, 9)).doesNotHaveDuplicates().hasSize(9);
    }

    @Test
    void familiarWorksDoNotFillTheFrontOfTheListAndRemainAvailableWhenNewCandidatesRunOut() {
        var known = new RecommendationReason(RecallChannel.INTEREST, null);
        List<RankedCandidate> ranked = new ArrayList<>();
        ranked.add(new RankedCandidate(1, 101, ArticleType.GAME, 1, false, 0, true, known));
        ranked.add(new RankedCandidate(2, 102, ArticleType.GAME, 0.9, false, 0, true, known));
        for (long id = 3; id <= 8; id++) ranked.add(candidate(id, 100 + id, ArticleType.GAME, .8 - id * .01, false));
        var result = reranker.rerank(ranked, 8);
        assertThat(result.getFirst().articleId()).isEqualTo(1);
        assertThat(result.subList(0, 6).stream().filter(RankedCandidate::familiar).count()).isEqualTo(1);
        assertThat(result).extracting(RankedCandidate::articleId).containsExactlyInAnyOrder(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L);
        assertThat(reranker.rerank(ranked.subList(0, 2), 20)).hasSize(2);
    }

    private List<Long> rerank(List<RankedCandidate> ranked, int limit) {
        return reranker.rerank(ranked, limit).stream().map(RankedCandidate::articleId).toList();
    }

    private static RankedCandidate video(long id, long authorId, double score) {
        return candidate(id, authorId, ArticleType.VIDEO, score, false);
    }

    private static RankedCandidate music(long id, long authorId, double score) {
        return candidate(id, authorId, ArticleType.MUSIC, score, false);
    }

    private static RankedCandidate candidate(long id, long authorId, ArticleType type, double score, boolean exploration) {
        RecallChannel channel = exploration ? RecallChannel.TRENDING : RecallChannel.INTEREST;
        return new RankedCandidate(id, authorId, type, score, exploration, new RecommendationReason(channel, null));
    }
}
