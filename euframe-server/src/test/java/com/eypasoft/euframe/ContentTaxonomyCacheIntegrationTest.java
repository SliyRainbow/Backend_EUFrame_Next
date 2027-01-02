package com.eypasoft.euframe;

import com.eypasoft.euframe.config.RedisCacheConfig;
import com.eypasoft.euframe.content.adapter.out.persistence.JdbcTaxonomyCatalogAdapter;
import com.eypasoft.euframe.content.api.ManageContentTaxonomyUseCase.TermCommand;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.query.ContentTaxonomyView.Term;
import com.eypasoft.euframe.content.application.port.out.TaxonomyCatalogPort;
import com.eypasoft.euframe.testsupport.MiddlewareImages;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * 验证作品分类目录通过 {@code content-taxonomy} 写入 Redis 缓存，
 * 包括重复读取命中缓存不回源数据库、增删改提交后立即全量失效、事务回滚保留缓存，
 * 以及 Redis 不可用时平滑回源。
 */
class ContentTaxonomyCacheIntegrationTest {

    @Test
    @SuppressWarnings("unchecked")
    void repeatedCatalogLookupsHitRedisWithJitteredTtl() {
        var cleanupJdbc = new JdbcTemplate(PostgresIntegrationDatabase.dataSource());
        cleanup(cleanupJdbc);
        try (var context = new AnnotationConfigApplicationContext(CacheTestConfiguration.class)) {
            var jdbc = context.getBean(NamedParameterJdbcTemplate.class);
            var catalog = context.getBean(TaxonomyCatalogPort.class);
            var tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));

            tx.executeWithoutResult(status -> catalog.insertTerm(
                    ArticleType.VIDEO,
                    new TermCommand("it-cache-anime", "缓存动画", "Cached Anime", "desc", "i-lucide-film", null, true, 10)));
            clearInvocations(jdbc);

            tx.executeWithoutResult(status -> {
                assertThat(catalog.findCatalog(ArticleType.VIDEO, true).terms())
                        .extracting(Term::key)
                        .contains("it-cache-anime");
                assertThat(catalog.findCatalog(null, false).terms())
                        .extracting(Term::key)
                        .contains("it-cache-anime");
            });

            for (int i = 0; i < 4; i++) {
                assertThat(catalog.findCatalog(ArticleType.VIDEO, true).terms())
                        .extracting(Term::key)
                        .contains("it-cache-anime");
                assertThat(catalog.findCatalog(null, false).terms())
                        .extracting(Term::key)
                        .contains("it-cache-anime");
            }

            verify(jdbc, times(2)).query(anyString(), any(SqlParameterSource.class), any(RowMapper.class));

            var redis = new StringRedisTemplate(context.getBean(LettuceConnectionFactory.class));
            for (String suffix : List.of("VIDEO:true", "ALL:false")) {
                String cacheKey = "euframe:cache:v2:content-taxonomy:" + suffix;
                assertThat(redis.hasKey(cacheKey)).as("Expected Redis key %s", cacheKey).isTrue();
                Long ttlSeconds = redis.getExpire(cacheKey, TimeUnit.SECONDS);
                assertThat(ttlSeconds)
                        .isNotNull()
                        .isBetween(Duration.ofMinutes(4).toSeconds(), Duration.ofMinutes(10).toSeconds());
            }
        } finally {
            cleanup(cleanupJdbc);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void termMutationsEvictCacheAfterCommitAndPreserveCacheOnRollback() {
        var cleanupJdbc = new JdbcTemplate(PostgresIntegrationDatabase.dataSource());
        cleanup(cleanupJdbc);
        try (var context = new AnnotationConfigApplicationContext(CacheTestConfiguration.class)) {
            var jdbc = context.getBean(NamedParameterJdbcTemplate.class);
            var catalog = context.getBean(TaxonomyCatalogPort.class);
            var tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
            var redis = new StringRedisTemplate(context.getBean(LettuceConnectionFactory.class));
            String videoActiveKey = "euframe:cache:v2:content-taxonomy:VIDEO:true";
            String allKey = "euframe:cache:v2:content-taxonomy:ALL:false";

            // 预热缓存
            catalog.findCatalog(ArticleType.VIDEO, true);
            catalog.findCatalog(null, false);
            assertThat(redis.hasKey(videoActiveKey)).isTrue();
            assertThat(redis.hasKey(allKey)).isTrue();
            clearInvocations(jdbc);

            // 事务回滚不应提前失效缓存
            tx.executeWithoutResult(status -> {
                catalog.insertTerm(ArticleType.VIDEO,
                        new TermCommand("it-cache-rb", "回滚项", "Rollback", null, null, true, 10));
                status.setRollbackOnly();
            });
            clearInvocations(jdbc);
            assertThat(redis.hasKey(videoActiveKey)).isTrue();
            assertThat(catalog.findCatalog(ArticleType.VIDEO, true).terms())
                    .extracting(Term::key)
                    .doesNotContain("it-cache-rb");
            verify(jdbc, times(0)).query(anyString(), any(SqlParameterSource.class), any(RowMapper.class));

            // insertTerm 提交后清空缓存
            Term created = tx.execute(status -> catalog.insertTerm(ArticleType.VIDEO,
                    new TermCommand("it-cache-live", "新增分类", "Live", null, null, true, 10)));
            assertThat(created).isNotNull();
            assertThat(redis.hasKey(videoActiveKey)).isFalse();
            assertThat(redis.hasKey(allKey)).isFalse();

            assertThat(catalog.findCatalog(ArticleType.VIDEO, true).terms())
                    .extracting(Term::key)
                    .contains("it-cache-live");
            assertThat(redis.hasKey(videoActiveKey)).isTrue();

            // updateTerm 提交后清空缓存
            tx.executeWithoutResult(status -> catalog.updateTerm(created.id(),
                    new TermCommand("it-cache-live", "更新后分类", "Updated", "d", "i-lucide-sparkles", null, true, 15)));
            assertThat(redis.hasKey(videoActiveKey)).isFalse();
            assertThat(catalog.findCatalog(ArticleType.VIDEO, true).terms())
                    .filteredOn(term -> "it-cache-live".equals(term.key()))
                    .singleElement()
                    .extracting(Term::nameZh, Term::icon)
                    .containsExactly("更新后分类", "i-lucide-sparkles");
            assertThat(redis.hasKey(videoActiveKey)).isTrue();

            // deleteTerm 提交后清空缓存
            tx.executeWithoutResult(status -> catalog.deleteTerm(created.id()));
            assertThat(redis.hasKey(videoActiveKey)).isFalse();
            assertThat(catalog.findCatalog(ArticleType.VIDEO, true).terms())
                    .extracting(Term::key)
                    .doesNotContain("it-cache-live");
        } finally {
            cleanup(cleanupJdbc);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void catalogLookupFallsBackToDatabaseWhenRedisIsUnavailable() {
        var cleanupJdbc = new JdbcTemplate(PostgresIntegrationDatabase.dataSource());
        cleanup(cleanupJdbc);
        try (var context = new AnnotationConfigApplicationContext(CacheTestConfiguration.class)) {
            var jdbc = context.getBean(NamedParameterJdbcTemplate.class);
            var catalog = context.getBean(TaxonomyCatalogPort.class);
            var redisContainer = context.getBean(GenericContainer.class);

            redisContainer.stop();

            assertThat(catalog.findCatalog(ArticleType.VIDEO, true)).isNotNull();
            verify(jdbc, times(1)).query(anyString(), any(SqlParameterSource.class), any(RowMapper.class));
        } finally {
            cleanup(cleanupJdbc);
        }
    }

    private static void cleanup(JdbcTemplate jdbc) {
        jdbc.update("UPDATE content.taxonomy_term SET parent_id = NULL WHERE term_key LIKE 'it-cache-%'");
        jdbc.update("DELETE FROM content.taxonomy_term WHERE term_key LIKE 'it-cache-%'");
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
        PlatformTransactionManager transactionManager() {
            return new DataSourceTransactionManager(PostgresIntegrationDatabase.dataSource());
        }

        @Bean
        NamedParameterJdbcTemplate namedParameterJdbcTemplate() {
            return spy(new NamedParameterJdbcTemplate(PostgresIntegrationDatabase.dataSource()));
        }

        @Bean
        TaxonomyCatalogPort taxonomyCatalogAdapter(NamedParameterJdbcTemplate jdbc) {
            return new JdbcTaxonomyCatalogAdapter(jdbc);
        }
    }
}
