package com.eypasoft.euframe.config;

import com.eypasoft.euframe.testsupport.MiddlewareImages;

import org.mockito.Mockito;

import com.eypasoft.euframe.content.application.query.ContentAccessPolicy;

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
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.beans.factory.ObjectProvider;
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
            when(reader.findPublishedSnapshot(42L)).thenReturn(Optional.empty());
            var query = context.getBean(GetContentArticleDetailUseCase.class);
            assertThat(query.getPublicDetail(42L)).isEmpty();
            verify(reader).findPublishedSnapshot(42L);
            assertThat(query.getPublicDetail(42L)).isEmpty();
            verify(reader, times(2)).findPublishedSnapshot(42L);
            var redis = new StringRedisTemplate(context.getBean(LettuceConnectionFactory.class));
            String cacheKey = "euframe:cache:v1:content-article:r" + new org.springframework.jdbc.core.JdbcTemplate(
                    PostgresIntegrationDatabase.dataSource()).queryForObject(
                    "SELECT revision FROM system.cache_revision WHERE cache_name='content-article'", Long.class) + ":42";
            assertThat(redis.hasKey(cacheKey)).isFalse();

            // Publishing after an empty read must become visible immediately; subsequent reads use Redis.
            var article = mock(ContentArticle.class);
            var detail = new ContentArticleDetailView(
                    "42", "7", ArticleType.VIDEO, ArticleStatus.PUBLISHED, ArticleVisibility.PUBLIC,
                    "published", "Published", "Summary", "<p>Body</p>", ContentRating.GENERAL,
                    Instant.parse("2026-09-24T09:40:00Z"), Instant.parse("2026-09-24T10:00:00Z"), 1L,
                    List.of(), List.of(), null, new ContentArticleDetailView.AuthorView("7", "Author", null),
                    new ContentArticleDetailView.StatisticsView(0L, 0L, 0L, 0L),
                    new ContentArticleDetailView.VideoContentView("VIDEO", List.of()));
            when(reader.findPublishedSnapshot(42L)).thenReturn(Optional.of(article));
            when(context.getBean(ArticleDetailViewAssembler.class).assemblePublic(article)).thenReturn(detail);
            assertThat(query.getPublicDetail(42L)).contains(detail);
            assertThat(redis.hasKey(cacheKey)).isTrue();
            assertThat(query.getPublicDetail(42L)).contains(detail);
            verify(reader, times(3)).findPublishedSnapshot(42L);

            // The same Redis entry serves all viewers, but no unlocked HTML crosses identities.
            redis.delete(cacheKey);
            when(context.getBean(ArticleDetailViewAssembler.class).assemblePublic(article)).thenReturn(
                    detail.withBodyHtml("<p>Public</p><div data-hide='pass'><p>private-token</p></div>"));
            assertThat(query.getPublicDetail(42L, 7L).orElseThrow().bodyHtml()).contains("private-token");
            assertThat(query.getPublicDetail(42L).orElseThrow().bodyHtml()).doesNotContain("private-token");
            assertThat(query.getPublicDetail(42L, 8L).orElseThrow().bodyHtml()).doesNotContain("private-token");
            verify(reader, times(4)).findPublishedSnapshot(42L);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableCaching(order = org.springframework.core.Ordered.LOWEST_PRECEDENCE - 1)
    @EnableTransactionManagement
    @Import(RedisCacheConfig.class)
    static class CacheTestConfiguration {
        @Bean(destroyMethod = "stop")
        GenericContainer<?> redisServer() {
            var container = new GenericContainer<>(MiddlewareImages.REDIS).withExposedPorts(6379);
            container.start();
            return container;
        }

        @Bean
        LettuceConnectionFactory redisConnectionFactory(GenericContainer<?> redisServer) {
            return new LettuceConnectionFactory(redisServer.getHost(), redisServer.getMappedPort(6379));
        }

        @Bean
        CacheResolver revisionCacheResolver(ObjectProvider<CacheManager> cacheManagers) {
            return new RevisionCacheResolver(cacheManagers,
                    new NamedParameterJdbcTemplate(PostgresIntegrationDatabase.dataSource()));
        }

        @Bean
        PlatformTransactionManager transactionManager() {
            return new DataSourceTransactionManager(PostgresIntegrationDatabase.dataSource());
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
                        (article, user) -> false, user -> java.util.Optional.empty()), Mockito.mock(ContentAccessPolicy.class));
        }
    }
}
