package com.eypasoft.euframe;

import com.eypasoft.euframe.config.RedisCacheConfig;
import com.eypasoft.euframe.content.api.query.TagStatistics;
import com.eypasoft.euframe.content.application.port.out.ContentRecommendationReader;
import com.eypasoft.euframe.content.application.query.ContentRecommendationQueryService;
import com.eypasoft.euframe.testsupport.MiddlewareImages;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.containers.GenericContainer;

import javax.sql.DataSource;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证全站标签分布通过 {@code content-tag-statistics} 写入 Redis 缓存，
 * 命中后既不再回源执行全表聚合，也不开启只读数据库事务，并在 Redis 不可用时平滑回源。
 */
class TagStatisticsCacheIntegrationTest {

    @Test
    void repeatedTagStatisticsCallsHitRedisWithoutRequeryingOrOpeningTransactions() {
        try (var context = new AnnotationConfigApplicationContext(CacheTestConfiguration.class)) {
            var reader = context.getBean(ContentRecommendationReader.class);
            var service = context.getBean(ContentRecommendationQueryService.class);
            var txManager = context.getBean(CountingTransactionManager.class);
            var expected = new TagStatistics(1_250, Map.of(1L, 80, 2L, 40, 3L, 450));

            when(reader.tagStatistics()).thenAnswer(invocation -> {
                assertThat(TransactionSynchronizationManager.isCurrentTransactionReadOnly()).isTrue();
                return expected;
            });

            assertThat(service.tagStatistics()).isEqualTo(expected);
            assertThat(txManager.starts.get()).isEqualTo(1);

            for (int i = 0; i < 10; i++) {
                assertThat(service.tagStatistics()).isEqualTo(expected);
            }

            verify(reader, times(1)).tagStatistics();
            assertThat(txManager.starts.get()).isEqualTo(1);

            var redis = new StringRedisTemplate(context.getBean(LettuceConnectionFactory.class));
            String cacheKey = "euframe:cache:v2:content-tag-statistics:global";
            assertThat(redis.hasKey(cacheKey)).isTrue();
            Long ttlSeconds = redis.getExpire(cacheKey, TimeUnit.SECONDS);
            assertThat(ttlSeconds)
                    .isNotNull()
                    .isBetween(Duration.ofMinutes(4).toSeconds(), Duration.ofMinutes(10).toSeconds());
        }
    }

    @Test
    void tagStatisticsFallsBackToSourceWhenRedisIsUnavailable() {
        try (var context = new AnnotationConfigApplicationContext(CacheTestConfiguration.class)) {
            var reader = context.getBean(ContentRecommendationReader.class);
            var service = context.getBean(ContentRecommendationQueryService.class);
            var redisContainer = context.getBean(GenericContainer.class);
            var expected = new TagStatistics(42, Map.of(7L, 5));
            when(reader.tagStatistics()).thenReturn(expected);

            redisContainer.stop();

            assertThat(service.tagStatistics()).isEqualTo(expected);
            verify(reader, times(1)).tagStatistics();
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    @Import({EuframeApplication.CachingConfig.class, RedisCacheConfig.class})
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
        CountingTransactionManager transactionManager() {
            return new CountingTransactionManager(PostgresIntegrationDatabase.dataSource());
        }

        @Bean
        ContentRecommendationReader recommendationReader() {
            return mock(ContentRecommendationReader.class);
        }

        @Bean
        ContentRecommendationQueryService queryService(ContentRecommendationReader reader) {
            return new ContentRecommendationQueryService(reader);
        }
    }

    static class CountingTransactionManager extends DataSourceTransactionManager {
        final AtomicInteger starts = new AtomicInteger();

        CountingTransactionManager(DataSource source) {
            super(source);
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            starts.incrementAndGet();
            super.doBegin(transaction, definition);
        }
    }
}
