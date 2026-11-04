package com.eypasoft.euframe.recommendation.engine.domain;

import com.eypasoft.euframe.content.application.query.ContentFeatures;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.recommendation.engine.domain.RelatedContentRanker.Source;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class RelatedContentRankerTest {
    private static final Instant NOW = Instant.parse("2026-09-25T00:00:00Z");
    /** 正在看的作品：100 号作者的视频 */
    private static final ContentFeatures SUBJECT = work(1, 100, ArticleType.VIDEO);

    private final RelatedContentRanker ranker = new RelatedContentRanker();

    @Test
    void coViewingOutweighsSharedTagsAndTheSameTypeTipsCloseCalls() {
        // 2 号相似一路第一 0.35；3 号标签第一 0.20；4 号标签第二 0.10；
        // 5 号热度第一 0.07 + 同类型 0.10；6 号同作者第一 0.08——和 5 号同为单路第一，但类型不同
        Map<Source, Map<Long, Double>> sources = Map.of(
                Source.SIMILAR, Map.of(2L, 0.8),
                Source.TAGS, Map.of(3L, 5.0, 4L, 2.0),
                Source.TRENDING, Map.of(5L, 3.0),
                Source.SAME_AUTHOR, Map.of(6L, 1.0));
        Map<Long, ContentFeatures> candidates = Map.of(
                2L, work(2, 200, ArticleType.MUSIC),
                3L, work(3, 300, ArticleType.MUSIC),
                4L, work(4, 400, ArticleType.MUSIC),
                5L, work(5, 500, ArticleType.VIDEO),
                6L, work(6, 100, ArticleType.MUSIC));

        assertThat(ranker.rank(SUBJECT, sources, candidates, 10)).containsExactly(2L, 3L, 5L, 4L, 6L);
    }

    @Test
    void theNextEpisodeComesThroughItsTitleBeforeAnyoneHasWatchedBoth() {
        // 8 号是同一系列的新一话：还没有共同观众，靠标题相近 0.30 + 同类型 0.10 排到标签第一的 3 号（0.20）前面
        Map<Source, Map<Long, Double>> sources = Map.of(
                Source.TAGS, Map.of(3L, 5.0),
                Source.TITLE, Map.of(8L, 0.9));
        Map<Long, ContentFeatures> candidates = Map.of(
                3L, work(3, 300, ArticleType.MUSIC),
                8L, work(8, 100, ArticleType.VIDEO));

        assertThat(ranker.rank(SUBJECT, sources, candidates, 10)).containsExactly(8L, 3L);
    }

    @Test
    void neverOffersTheWorkItselfOrOneTheViewerCannotSee() {
        // 协同过滤的候选不经可见性过滤：7 号超出分级，补特征时拿不到，就不该出现
        Map<Source, Map<Long, Double>> sources = Map.of(Source.SIMILAR, Map.of(1L, 9.0, 2L, 1.0, 7L, 5.0));

        assertThat(ranker.rank(SUBJECT, sources, Map.of(2L, work(2, 200, ArticleType.MUSIC)), 10))
                .containsExactly(2L);
    }

    @Test
    void oneAuthorGetsAtMostTwoSlotsUnlessNothingElseIsLeft() {
        Map<Long, Double> tags = Map.of(11L, 10.0, 12L, 9.0, 13L, 8.0, 14L, 7.0, 15L, 1.0);
        Map<Long, ContentFeatures> candidates = new HashMap<>();
        for (long id = 11; id <= 14; id++) candidates.put(id, work(id, 900, ArticleType.MUSIC));
        candidates.put(15L, work(15, 901, ArticleType.MUSIC));

        assertThat(ranker.rank(SUBJECT, Map.of(Source.TAGS, tags), candidates, 3)).containsExactly(11L, 12L, 15L);
        // 凑不满一页时，超出的按分数补在后面
        assertThat(ranker.rank(SUBJECT, Map.of(Source.TAGS, tags), candidates, 5))
                .containsExactly(11L, 12L, 15L, 13L, 14L);
    }

    private static ContentFeatures work(long id, long authorId, ArticleType type) {
        return new ContentFeatures(id, authorId, type, NOW, List.of());
    }
}
