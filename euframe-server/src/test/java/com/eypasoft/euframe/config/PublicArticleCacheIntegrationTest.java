package com.eypasoft.euframe.config;

import com.eypasoft.euframe.content.application.query.ContentBodyAccessService;
import com.eypasoft.euframe.content.adapter.out.sanitization.JsoupContentBodyPolicy;
import com.eypasoft.euframe.content.application.query.CachedContentArticleDetails;
import com.eypasoft.euframe.content.application.port.out.ArticleRevisionPort;
import com.eypasoft.euframe.content.application.port.in.GetContentArticleDetailUseCase;
import com.eypasoft.euframe.content.application.port.out.ContentArticleReader;
import com.eypasoft.euframe.content.application.query.ArticleDetailViewAssembler;
import com.eypasoft.euframe.content.application.query.ArticleRevisionViewAssembler;
import com.eypasoft.euframe.content.application.query.ContentArticleDetailQueryService;
import com.eypasoft.euframe.content.application.query.ContentArticleDetailView;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ArticleVisibility;
import com.eypasoft.euframe.content.domain.model.ContentArticle;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import org.junit.jupiter.api.Test;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.interceptor.CacheResolver;
import org.springframework.cache.interceptor.SimpleCacheResolver;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;

import java.util.Optional;
import java.util.List;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Exercise the actual cache interceptor and production Redis null/serialization policy. */
class PublicArticleCacheIntegrationTest {
    @Test
    void unpublishedOrMissingArticlesReturnEmptyWithoutCacheErrorsOrDuplicateSourceReads() {
        try (var context = new AnnotationConfigApplicationContext(CacheTestConfiguration.class)) {
            var reader = context.getBean(ContentArticleReader.class);
            when(reader.findPubliclyReadable(42L)).thenReturn(Optional.empty());
            var query = context.getBean(GetContentArticleDetailUseCase.class);
            assertThat(query.getPublicDetail(42L)).isEmpty();
            verify(reader).findPubliclyReadable(42L);
            assertThat(query.getPublicDetail(42L)).isEmpty();
            verify(reader, times(2)).findPubliclyReadable(42L);
            var redis = new StringRedisTemplate(context.getBean(LettuceConnectionFactory.class));
            assertThat(redis.hasKey("euframe:cache:v1:content-article:42")).isFalse();

            // Publishing after an empty read must become visible immediately; subsequent reads use Redis.
            var article = mock(ContentArticle.class);
            var detail = new ContentArticleDetailView(
                    "42", "7", ArticleType.VIDEO, ArticleStatus.PUBLISHED, ArticleVisibility.PUBLIC,
                    "published", "Published", "Summary", "<p>Body</p>", ContentRating.GENERAL,
                    Instant.parse("2026-09-24T09:40:00Z"), Instant.parse("2026-09-24T10:00:00Z"), 1L,
                    List.of(), List.of(), null, new ContentArticleDetailView.AuthorView("7", "Author", null),
                    new ContentArticleDetailView.StatisticsView(0L, 0L, 0L, 0L),
                    new ContentArticleDetailView.VideoContentView("VIDEO", List.of()));
            when(reader.findPubliclyReadable(42L)).thenReturn(Optional.of(article));
            when(context.getBean(ArticleDetailViewAssembler.class).assemblePublic(article)).thenReturn(detail);
            assertThat(query.getPublicDetail(42L)).contains(detail);
            assertThat(redis.hasKey("euframe:cache:v1:content-article:42")).isTrue();
            assertThat(query.getPublicDetail(42L)).contains(detail);
            verify(reader, times(3)).findPubliclyReadable(42L);

            // The same Redis entry serves all viewers, but no unlocked HTML crosses identities.
            context.getBean(CacheManager.class).getCache("content-article").clear();
            when(context.getBean(ArticleDetailViewAssembler.class).assemblePublic(article)).thenReturn(
                    detail.withBodyHtml("<p>Public</p><div data-hide='pass'><p>private-token</p></div>"));
            assertThat(query.getPublicDetail(42L, 7L).orElseThrow().bodyHtml()).contains("private-token");
            assertThat(query.getPublicDetail(42L).orElseThrow().bodyHtml()).doesNotContain("private-token");
            assertThat(query.getPublicDetail(42L, 8L).orElseThrow().bodyHtml()).doesNotContain("private-token");
            verify(reader, times(4)).findPubliclyReadable(42L);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableCaching
    @Import(RedisCacheConfig.class)
    static class CacheTestConfiguration {
        @Bean(destroyMethod = "stop")
        GenericContainer<?> redisServer() {
            var container = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);
            container.start();
            return container;
        }

        @Bean
        LettuceConnectionFactory redisConnectionFactory(GenericContainer<?> redisServer) {
            return new LettuceConnectionFactory(redisServer.getHost(), redisServer.getMappedPort(6379));
        }

        @Bean
        CacheResolver revisionCacheResolver(CacheManager cacheManager) {
            // Namespace revision behavior has separate PostgreSQL tests; this probe targets null cache values.
            return new SimpleCacheResolver(cacheManager);
        }

        @Bean
        ContentArticleReader articleReader() { return mock(ContentArticleReader.class); }

        @Bean
        ArticleDetailViewAssembler detailViews() { return mock(ArticleDetailViewAssembler.class); }

        @Bean
        CachedContentArticleDetails cached(ContentArticleReader reader, ArticleDetailViewAssembler views) {
            return new CachedContentArticleDetails(reader, views);
        }

        @Bean
        ContentArticleDetailQueryService query(ContentArticleReader reader, ArticleDetailViewAssembler detailViews,
                CachedContentArticleDetails cached) {
            return new ContentArticleDetailQueryService(reader, detailViews,
                    mock(ArticleRevisionPort.class), mock(ArticleRevisionViewAssembler.class), cached,
                new ContentBodyAccessService(new JsoupContentBodyPolicy(),
                        (article, user) -> false, user -> java.util.Optional.empty()));
        }
    }
}
