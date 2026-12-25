package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.api.query.ContentCreatorView;

import com.eypasoft.euframe.content.api.RankContentCreatorsUseCase;
import com.eypasoft.euframe.content.application.port.out.CreatorRankingReader;
import com.eypasoft.euframe.content.api.model.ContentRating;
import org.junit.jupiter.api.Test;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 创作者榜走真实的 Spring 缓存代理：钉住缓存键的划分，尤其是分级必须进键。 */
class ContentCreatorRankingQueryServiceTest {

    @Test
    void computesEachRankingOncePerSizeAndRating() {
        try (var context = new AnnotationConfigApplicationContext(CachingConfiguration.class)) {
            var ranking = context.getBean(RankContentCreatorsUseCase.class);
            var reader = context.getBean(RecordingReader.class);

            ranking.topCreators(60, ContentRating.GENERAL);
            ranking.topCreators(60, ContentRating.GENERAL);
            // 分级缺失按最严处理，与 GENERAL 同一份
            ranking.topCreators(60, null);
            // 超出上限的条数截到上限，与上限同一份
            ranking.topCreators(RankContentCreatorsUseCase.MAX_LIMIT, ContentRating.GENERAL);
            ranking.topCreators(RankContentCreatorsUseCase.MAX_LIMIT + 1, ContentRating.GENERAL);

            assertThat(reader.requests).containsExactly("60:GENERAL", "100:GENERAL");
        }
    }

    @Test
    void neverServesOneRatingsRankingToAnother() {
        try (var context = new AnnotationConfigApplicationContext(CachingConfiguration.class)) {
            var ranking = context.getBean(RankContentCreatorsUseCase.class);

            ranking.topCreators(60, ContentRating.ADULT);

            assertThat(ranking.topCreators(60, ContentRating.GENERAL))
                    .extracting(ContentCreatorView::authorId).containsExactly(1L);
            assertThat(ranking.topCreators(60, ContentRating.TEEN))
                    .extracting(ContentCreatorView::authorId).containsExactly(2L);
            assertThat(ranking.topCreators(60, ContentRating.ADULT))
                    .extracting(ContentCreatorView::authorId).containsExactly(3L);
        }
    }

    @Test
    void aNonPositiveSizeIsAnsweredWithoutTouchingTheReaderOrTheCache() {
        try (var context = new AnnotationConfigApplicationContext(CachingConfiguration.class)) {
            assertThat(context.getBean(RankContentCreatorsUseCase.class).topCreators(0, ContentRating.GENERAL)).isEmpty();
            assertThat(context.getBean(RecordingReader.class).requests).isEmpty();
        }
    }

    /** 分级越高榜单越不同：用榜首作者的 id 区分是哪一份。 */
    static final class RecordingReader implements CreatorRankingReader {
        final List<String> requests = new ArrayList<>();

        @Override
        public List<ContentCreatorView> topCreators(int limit, ContentRating viewerRating) {
            requests.add(limit + ":" + viewerRating.name());
            return List.of(new ContentCreatorView(viewerRating.ordinal() + 1L, 3, 100, 10));
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableCaching
    static class CachingConfiguration {
        @Bean CacheManager cacheManager() { return new ConcurrentMapCacheManager("content-creator-ranking"); }
        @Bean RecordingReader reader() { return new RecordingReader(); }
        @Bean ContentCreatorRankingQueryService ranking(RecordingReader reader) {
            return new ContentCreatorRankingQueryService(reader);
        }
    }
}
