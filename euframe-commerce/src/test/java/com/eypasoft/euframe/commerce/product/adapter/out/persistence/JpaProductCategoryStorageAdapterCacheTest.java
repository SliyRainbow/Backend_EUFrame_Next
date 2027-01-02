package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import com.eypasoft.euframe.commerce.product.application.port.out.ProductCategoryPersistencePort;
import com.eypasoft.euframe.commerce.product.domain.ProductCategory;
import org.junit.jupiter.api.Test;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 通过真实 Spring 缓存代理验证 {@link JpaProductCategoryStorageAdapter} 与 {@link ProductCategoryCache}
 * 的命中复用、领域重建与写操作失效语义。
 */
class JpaProductCategoryStorageAdapterCacheTest {

    @Test
    void repeatedFindActiveHitsRepositoryOnceAndRehydratesDomainInstances() {
        try (var context = new AnnotationConfigApplicationContext(CachingConfiguration.class)) {
            var repository = context.getBean(ProductCategoryRepository.class);
            var storage = context.getBean(ProductCategoryPersistencePort.class);

            ProductCategoryEntity root = entity(1L, null, "acrylic", "亚克力", "立牌与挂件", 0, true);
            ProductCategoryEntity child = entity(2L, 1L, "standee", "立牌", null, 1, true);
            when(repository.findByActiveTrueOrderByPositionAscIdAsc()).thenReturn(List.of(root, child));

            List<ProductCategory> first = storage.findActive();
            List<ProductCategory> second = storage.findActive();

            verify(repository, times(1)).findByActiveTrueOrderByPositionAscIdAsc();
            assertThat(first).hasSize(2);
            assertThat(second).hasSize(2);
            assertThat(first.get(0)).isNotSameAs(second.get(0));

            assertThat(second.get(0).id()).isEqualTo(1L);
            assertThat(second.get(0).parentId()).isNull();
            assertThat(second.get(0).slug()).isEqualTo("acrylic");
            assertThat(second.get(0).displayName()).isEqualTo("亚克力");
            assertThat(second.get(0).description()).isEqualTo("立牌与挂件");
            assertThat(second.get(0).position()).isEqualTo(0);
            assertThat(second.get(0).active()).isTrue();

            assertThat(second.get(1).id()).isEqualTo(2L);
            assertThat(second.get(1).parentId()).isEqualTo(1L);
            assertThat(second.get(1).slug()).isEqualTo("standee");
            assertThat(second.get(1).displayName()).isEqualTo("立牌");
            assertThat(second.get(1).description()).isNull();
            assertThat(second.get(1).position()).isEqualTo(1);
            assertThat(second.get(1).active()).isTrue();
        }
    }

    @Test
    void saveAndDeleteEvictActiveCategoryCache() {
        try (var context = new AnnotationConfigApplicationContext(CachingConfiguration.class)) {
            var repository = context.getBean(ProductCategoryRepository.class);
            var storage = context.getBean(ProductCategoryPersistencePort.class);

            ProductCategoryEntity initial = entity(1L, null, "acrylic", "亚克力", null, 0, true);
            ProductCategoryEntity created = entity(2L, null, "badges", "徽章", "马口铁吧唧", 1, true);
            ProductCategoryEntity updated = entity(2L, null, "badges", "吧唧徽章", "马口铁吧唧", 1, true);

            when(repository.findByActiveTrueOrderByPositionAscIdAsc())
                    .thenReturn(
                            List.of(initial),
                            List.of(initial, created),
                            List.of(initial, updated),
                            List.of(initial)
                    );
            when(repository.findById(2L)).thenReturn(Optional.of(created));
            when(repository.save(any(ProductCategoryEntity.class))).thenReturn(created, updated);
            doNothing().when(repository).deleteById(2L);

            // 预热缓存
            assertThat(storage.findActive()).extracting(ProductCategory::slug).containsExactly("acrylic");
            assertThat(storage.findActive()).extracting(ProductCategory::slug).containsExactly("acrylic");

            // 新建分类后失效缓存
            storage.save(ProductCategory.create("badges", "徽章", "马口铁吧唧", null, 1));
            assertThat(storage.findActive()).extracting(ProductCategory::slug).containsExactly("acrylic", "badges");

            // 更新分类后失效缓存
            ProductCategory toUpdate = ProductCategory.rehydrate(2L, null, "badges", "徽章", "马口铁吧唧", 1, true);
            toUpdate.update("badges", "吧唧徽章", "马口铁吧唧", 1);
            storage.save(toUpdate);
            assertThat(storage.findActive()).extracting(ProductCategory::displayName)
                    .containsExactly("亚克力", "吧唧徽章");

            // 删除分类后失效缓存
            storage.deleteById(2L);
            assertThat(storage.findActive()).extracting(ProductCategory::slug).containsExactly("acrylic");

            verify(repository, times(4)).findByActiveTrueOrderByPositionAscIdAsc();
        }
    }

    @Test
    void failedSaveAndDeleteDoNotEvictActiveCategoryCache() {
        try (var context = new AnnotationConfigApplicationContext(CachingConfiguration.class)) {
            var repository = context.getBean(ProductCategoryRepository.class);
            var storage = context.getBean(ProductCategoryPersistencePort.class);

            ProductCategoryEntity initial = entity(1L, null, "acrylic", "亚克力", null, 0, true);
            when(repository.findByActiveTrueOrderByPositionAscIdAsc()).thenReturn(List.of(initial));
            when(repository.save(any(ProductCategoryEntity.class)))
                    .thenThrow(new DataIntegrityViolationException("duplicate slug"));
            doThrow(new DataIntegrityViolationException("has children")).when(repository).deleteById(1L);

            assertThat(storage.findActive()).extracting(ProductCategory::slug).containsExactly("acrylic");

            assertThatThrownBy(() -> storage.save(ProductCategory.create("acrylic", "重复", null, null, 0)))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> storage.deleteById(1L))
                    .isInstanceOf(DataIntegrityViolationException.class);

            assertThat(storage.findActive()).extracting(ProductCategory::slug).containsExactly("acrylic");
            verify(repository, times(1)).findByActiveTrueOrderByPositionAscIdAsc();
        }
    }

    private static ProductCategoryEntity entity(long id, Long parentId, String slug, String displayName,
                                                String description, int position, boolean active) {
        ProductCategoryEntity entity = new ProductCategoryEntity(slug, displayName);
        ReflectionTestUtils.setField(entity, "id", id);
        entity.setParentId(parentId);
        entity.setDescription(description);
        entity.setPosition(position);
        entity.setActive(active);
        return entity;
    }

    @Configuration(proxyBeanMethods = false)
    @EnableCaching(proxyTargetClass = true)
    static class CachingConfiguration {
        @Bean
        CacheManager cacheManager() {
            return new ConcurrentMapCacheManager(ProductCategoryCache.CACHE_NAME);
        }

        @Bean
        ProductCategoryRepository productCategoryRepository() {
            return mock(ProductCategoryRepository.class);
        }

        @Bean
        ProductCategoryCache productCategoryCache(ProductCategoryRepository repository) {
            return new ProductCategoryCache(repository);
        }

        @Bean
        ProductCategoryPersistencePort productCategoryStorageAdapter(
                ProductCategoryRepository repository, ProductCategoryCache cache) {
            return new JpaProductCategoryStorageAdapter(
                    repository, cache, Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC));
        }
    }
}
