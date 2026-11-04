package com.eypasoft.euframe.config;

import com.eypasoft.euframe.objectstorage.DeliveryMode;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderFactory;
import com.eypasoft.euframe.objectstorage.StorageAdapterDescriptor;
import com.eypasoft.euframe.objectstorage.StorageAdapterRegistry;
import com.eypasoft.euframe.objectstorage.StorageLocationCatalog;
import com.eypasoft.euframe.objectstorage.StorageLocationDefinition;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * B30 存储客户端生命周期：缓存复用、配置更新走宽限期延迟关闭（在途请求
 * 仍持旧客户端）、竞态只保留一个实例、进程关闭全部清理。
 * provider 桩用动态代理实现 SPI 的全部方法，close() 计数。
 */
class ObjectStorageConfigurationTest {

    @Test
    void repeatedHotUpdatesRetainEveryRetiredInstanceUntilShutdown() {
        StubFactory factory = new StubFactory();
        StubCatalog catalog = new StubCatalog(location("a", Instant.parse("2026-01-01T00:00:00Z")));
        var registry = new ObjectStorageConfiguration.LocationAwareRegistry(catalog, new StorageAdapterRegistry(List.of(factory)));
        registry.active();
        catalog.switchTo(location("b", Instant.parse("2026-02-01T00:00:00Z")));
        registry.active();
        catalog.switchTo(location("c", Instant.parse("2026-03-01T00:00:00Z")));
        registry.active();
        registry.close();
        assertThat(factory.created).hasSize(3);
        assertThat(factory.created).allSatisfy(p -> assertThat(p.closeCount.get()).isEqualTo(1));
        registry.close();
        assertThat(factory.created).allSatisfy(p -> assertThat(p.closeCount.get()).isEqualTo(1));
    }

    /** close() 可计数的 provider 桩：ObjectStorageProvider 的方法全部抛 UnsupportedOperationException。 */
    private static final class StubProvider {
        final String id;
        final AtomicInteger closeCount = new AtomicInteger();
        final ObjectStorageProvider proxy;

        StubProvider(String id) {
            this.id = id;
            this.proxy = (ObjectStorageProvider) java.lang.reflect.Proxy.newProxyInstance(
                    ObjectStorageProvider.class.getClassLoader(),
                    // AutoCloseable 必须在代理接口里：注册表按 instanceof AutoCloseable 关闭。
                    new Class<?>[]{ObjectStorageProvider.class, AutoCloseable.class},
                    (unused, method, args) -> {
                        if ("close".equals(method.getName())) {
                            closeCount.incrementAndGet();
                            return null;
                        }
                        if ("describe".equals(method.getName())) return null;
                        if ("toString".equals(method.getName())) return "stub-provider-" + id;
                        if ("equals".equals(method.getName())) return args[0] == proxy();
                        if ("hashCode".equals(method.getName())) return System.identityHashCode(this);
                        throw new UnsupportedOperationException(method.getName());
                    });
        }

        private Object proxy() {
            return proxy;
        }
    }

    private static final class StubFactory implements ObjectStorageProviderFactory {
        final List<StubProvider> created = new java.util.concurrent.CopyOnWriteArrayList<>();
        java.util.concurrent.CyclicBarrier creationBarrier;

        @Override
        public StorageAdapterDescriptor descriptor() {
            return new StorageAdapterDescriptor("stub", "Stub", "test", List.of(), List.of(DeliveryMode.APPLICATION_STREAM));
        }

        @Override
        public ObjectStorageProvider create(StorageLocationDefinition location) {
            if (creationBarrier != null) {
                try { creationBarrier.await(5, java.util.concurrent.TimeUnit.SECONDS); }
                catch (Exception failure) { throw new IllegalStateException(failure); }
            }
            StubProvider provider = new StubProvider(location.settings().getOrDefault("instance", "default"));
            created.add(provider);
            return provider.proxy;
        }
    }

    private static final class StubCatalog implements StorageLocationCatalog {
        private StorageLocationDefinition current;

        StubCatalog(StorageLocationDefinition initial) {
            this.current = initial;
        }

        void switchTo(StorageLocationDefinition next) {
            this.current = next;
        }

        @Override
        public Optional<StorageLocationDefinition> find(String locationCode) {
            return findAny(locationCode);
        }

        @Override
        public Optional<StorageLocationDefinition> findAny(String locationCode) {
            return current.locationCode().equals(locationCode) ? Optional.of(current) : Optional.empty();
        }

        @Override
        public Optional<StorageLocationDefinition> defaultUploadLocation() {
            return Optional.of(current);
        }

        @Override
        public List<StorageLocationDefinition> allEnabled() {
            return List.of(current);
        }

        @Override
        public List<String> allLocationCodes() { return List.of(current.locationCode()); }
    }

    private static StorageLocationDefinition location(String instance, Instant updatedAt) {
        return new StorageLocationDefinition("loc-1", "Location 1", "stub", true, true,
                DeliveryMode.APPLICATION_STREAM, "", java.util.Map.of("instance", instance), java.util.Map.of(), updatedAt);
    }

    @Test
    void reusesCachedProviderWhileLocationConfigIsUnchanged() {
        StubFactory factory = new StubFactory();
        StubCatalog catalog = new StubCatalog(location("a", Instant.parse("2026-01-01T00:00:00Z")));
        ObjectStorageConfiguration.LocationAwareRegistry registry =
                new ObjectStorageConfiguration.LocationAwareRegistry(catalog, new StorageAdapterRegistry(List.of(factory)));

        ObjectStorageProvider first = registry.active();
        ObjectStorageProvider second = registry.active();

        assertThat(first).isSameAs(second);
        assertThat(factory.created).hasSize(1);
        registry.close();
        assertThat(factory.created.getFirst().closeCount.get()).isEqualTo(1);
    }

    @Test
    void configUpdateKeepsOldProviderOpenDuringGracePeriodAndClosesItAfter() {
        StubFactory factory = new StubFactory();
        StubCatalog catalog = new StubCatalog(location("a", Instant.parse("2026-01-01T00:00:00Z")));
        ObjectStorageConfiguration.LocationAwareRegistry registry =
                new ObjectStorageConfiguration.LocationAwareRegistry(catalog, new StorageAdapterRegistry(List.of(factory)));

        ObjectStorageProvider oldProvider = registry.active();
        catalog.switchTo(location("b", Instant.parse("2026-02-01T00:00:00Z")));
        ObjectStorageProvider newProvider = registry.active();

        assertThat(newProvider).isNotSameAs(oldProvider);
        // 宽限期内旧客户端不关闭：在途请求（正持有旧 provider）不受影响。
        assertThat(factory.created.get(0).closeCount.get()).isZero();

        registry.close(); // 进程关闭时立即补上关闭，不等宽限期。
        assertThat(factory.created.get(0).closeCount.get()).isEqualTo(1);
        assertThat(factory.created.get(1).closeCount.get()).isEqualTo(1);
    }

    @Test
    void concurrentCreationKeepsExactlyOneInstancePerLocationVersion() throws Exception {
        StubFactory factory = new StubFactory();
        StubCatalog catalog = new StubCatalog(location("a", Instant.parse("2026-01-01T00:00:00Z")));
        ObjectStorageConfiguration.LocationAwareRegistry registry =
                new ObjectStorageConfiguration.LocationAwareRegistry(catalog, new StorageAdapterRegistry(List.of(factory)));

        int threads = 8;
        factory.creationBarrier = new java.util.concurrent.CyclicBarrier(threads);
        List<java.util.concurrent.Future<ObjectStorageProvider>> results = new ArrayList<>();
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
        for (int i = 0; i < threads; i++) {
            results.add(pool.submit(registry::active));
        }
        ObjectStorageProvider first = results.get(0).get();
        for (java.util.concurrent.Future<ObjectStorageProvider> result : results) {
            assertThat(result.get()).isSameAs(first);
        }
        // 多余实例在竞态中立即关闭，不泄漏。
        int closedImmediately = factory.created.stream().mapToInt(p -> p.closeCount.get()).sum();
        assertThat(factory.created.size()).isGreaterThan(1);
        assertThat(closedImmediately).isEqualTo(factory.created.size() - 1);
        pool.shutdown();
        registry.close();
    }
}
