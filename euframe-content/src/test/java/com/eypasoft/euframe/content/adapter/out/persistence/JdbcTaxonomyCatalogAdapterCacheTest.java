package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.api.ManageContentTaxonomyUseCase.TermCommand;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.query.ContentTaxonomyView;
import com.eypasoft.euframe.content.application.port.out.TaxonomyCatalogPort;
import org.junit.jupiter.api.Test;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 通过真实 Spring 缓存代理验证 {@link JdbcTaxonomyCatalogAdapter} 的缓存键隔离与写操作全量失效。
 */
class JdbcTaxonomyCatalogAdapterCacheTest {

    @Test
    @SuppressWarnings("unchecked")
    void repeatedFindCatalogHitsCacheAndSeparatesKeysByArticleTypeAndActiveOnly() {
        try (var context = new AnnotationConfigApplicationContext(CachingConfiguration.class)) {
            var jdbc = context.getBean(NamedParameterJdbcTemplate.class);
            var catalog = context.getBean(TaxonomyCatalogPort.class);

            var videoTerm = new ContentTaxonomyView.Term(
                    1L, ArticleType.VIDEO, "anime", "动画", "Anime", null, null, null, true, 10);
            var inactiveTerm = new ContentTaxonomyView.Term(
                    2L, ArticleType.VIDEO, "legacy", "旧分类", "Legacy", null, null, null, false, 20);
            var musicTerm = new ContentTaxonomyView.Term(
                    3L, ArticleType.MUSIC, "ost", "原声", "OST", null, null, null, true, 10);

            when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                    .thenReturn(List.of(videoTerm), List.of(videoTerm, inactiveTerm), List.of(videoTerm, musicTerm));

            assertThat(catalog.findCatalog(ArticleType.VIDEO, true).terms()).containsExactly(videoTerm);
            assertThat(catalog.findCatalog(ArticleType.VIDEO, true).terms()).containsExactly(videoTerm);

            assertThat(catalog.findCatalog(ArticleType.VIDEO, false).terms()).containsExactly(videoTerm, inactiveTerm);
            assertThat(catalog.findCatalog(ArticleType.VIDEO, false).terms()).containsExactly(videoTerm, inactiveTerm);

            assertThat(catalog.findCatalog(null, true).terms()).containsExactly(videoTerm, musicTerm);
            assertThat(catalog.findCatalog(null, true).terms()).containsExactly(videoTerm, musicTerm);

            verify(jdbc, times(3)).query(anyString(), any(SqlParameterSource.class), any(RowMapper.class));
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void insertUpdateAndDeleteEvictAllCachedCatalogEntries() {
        try (var context = new AnnotationConfigApplicationContext(CachingConfiguration.class)) {
            var jdbc = context.getBean(NamedParameterJdbcTemplate.class);
            var catalog = context.getBean(TaxonomyCatalogPort.class);

            var v1 = new ContentTaxonomyView.Term(
                    1L, ArticleType.VIDEO, "anime", "动画", "Anime", null, null, null, true, 10);
            var v2 = new ContentTaxonomyView.Term(
                    2L, ArticleType.VIDEO, "music-video", "音乐视频", "MV", null, null, null, true, 20);
            var v2Updated = new ContentTaxonomyView.Term(
                    2L, ArticleType.VIDEO, "music-video", "新音乐视频", "MV2", null, null, null, true, 20);

            when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                    .thenReturn(
                            List.of(v1),
                            List.of(v1, v2),
                            List.of(2L),
                            List.of(v1, v2Updated),
                            List.of(v1)
                    );
            when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Long.class)))
                    .thenReturn(2L);
            when(jdbc.query(anyString(), anyMap(), any(RowMapper.class)))
                    .thenReturn(List.of(v2), List.of(v2Updated));
            when(jdbc.update(anyString(), anyMap())).thenReturn(1);

            // 预热缓存
            assertThat(catalog.findCatalog(ArticleType.VIDEO, true).terms()).containsExactly(v1);
            assertThat(catalog.findCatalog(ArticleType.VIDEO, true).terms()).containsExactly(v1);

            // insertTerm 失效缓存
            catalog.insertTerm(ArticleType.VIDEO,
                    new TermCommand("music-video", "音乐视频", "MV", null, null, true, 20));
            assertThat(catalog.findCatalog(ArticleType.VIDEO, true).terms()).containsExactly(v1, v2);

            // updateTerm 失效缓存
            catalog.updateTerm(2L,
                    new TermCommand("music-video", "新音乐视频", "MV2", null, null, true, 20));
            assertThat(catalog.findCatalog(ArticleType.VIDEO, true).terms()).containsExactly(v1, v2Updated);

            // deleteTerm 失效缓存
            catalog.deleteTerm(2L);
            assertThat(catalog.findCatalog(ArticleType.VIDEO, true).terms()).containsExactly(v1);

            // 4 次 findCatalog 回源 + 1 次 updateTerm 的 RETURNING id 查询 = 5 次 SqlParameterSource 查询
            verify(jdbc, times(5)).query(anyString(), any(SqlParameterSource.class), any(RowMapper.class));
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void failedWriteDoesNotEvictCachedCatalog() {
        try (var context = new AnnotationConfigApplicationContext(CachingConfiguration.class)) {
            var jdbc = context.getBean(NamedParameterJdbcTemplate.class);
            var catalog = context.getBean(TaxonomyCatalogPort.class);

            var term = new ContentTaxonomyView.Term(
                    1L, ArticleType.VIDEO, "anime", "动画", "Anime", null, null, null, true, 10);
            when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                    .thenReturn(List.of(term));
            when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Long.class)))
                    .thenThrow(new DataIntegrityViolationException("duplicate key"));
            when(jdbc.update(anyString(), anyMap())).thenReturn(0);

            assertThat(catalog.findCatalog(ArticleType.VIDEO, true).terms()).containsExactly(term);

            assertThatThrownBy(() -> catalog.insertTerm(ArticleType.VIDEO,
                    new TermCommand("anime", "动画", "Anime", null, null, true, 10)))
                    .isInstanceOf(BusinessException.class);
            assertThatThrownBy(() -> catalog.deleteTerm(999L))
                    .isInstanceOf(BusinessException.class);

            assertThat(catalog.findCatalog(ArticleType.VIDEO, true).terms()).containsExactly(term);
            verify(jdbc, times(1)).query(anyString(), any(SqlParameterSource.class), any(RowMapper.class));
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableCaching
    static class CachingConfiguration {
        @Bean
        CacheManager cacheManager() {
            return new ConcurrentMapCacheManager("content-taxonomy");
        }

        @Bean
        NamedParameterJdbcTemplate namedParameterJdbcTemplate() {
            return mock(NamedParameterJdbcTemplate.class);
        }

        @Bean
        TaxonomyCatalogPort taxonomyCatalogAdapter(NamedParameterJdbcTemplate jdbc) {
            return new JdbcTaxonomyCatalogAdapter(jdbc);
        }
    }
}
