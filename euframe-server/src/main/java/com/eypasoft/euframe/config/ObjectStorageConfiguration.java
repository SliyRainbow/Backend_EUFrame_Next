package com.eypasoft.euframe.config;

import com.eypasoft.euframe.objectstorage.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Plugin-based object storage composition root. Core modules know only location codes; each adapter
 * plugin contributes an {@link ObjectStorageProviderFactory} bean.
 */
@Configuration
public class ObjectStorageConfiguration {

    @Bean
    ObjectStorageProviderRegistry objectStorageProviderRegistry(
            StorageLocationCatalog locations, List<ObjectStorageProviderFactory> factoryList) {
        return new LocationAwareRegistry(locations, factoryList);
    }

    /**
     * Provider 缓存 + 配置热更新（B30 生命周期修复）：
     *
     * <ul>
     *   <li>工厂创建（含网络初始化）在 map 锁之外执行——同 locationCode 的并发请求
     *       不再互相阻塞在桶锁上；写入用 {@code replace} 语义收敛竞态：两个线程同时
     *       创建时，只有时间戳匹配的实例能入驻，输家丢弃自己的实例并复用赢家。</li>
     *   <li>配置更新后旧 provider 不立即关闭：在途请求可能正持有旧客户端。进入
     *       宽限期（默认 5 分钟）后由单线程调度器延迟关闭，期间到期的引用全部放行。</li>
     *   <li>进程关闭时同步关闭全部活跃 provider 与已排队的延迟关闭任务。</li>
     * </ul>
     */
    static final class LocationAwareRegistry implements ObjectStorageProviderRegistry, AutoCloseable {
        private static final Logger log = LoggerFactory.getLogger(LocationAwareRegistry.class);
        /** 在途请求完成宽限期；超过该时间的旧客户端视为泄漏引用，放弃等待。 */
        private static final Duration CLOSE_GRACE = Duration.ofMinutes(5);

        private final StorageLocationCatalog locations;
        private final Map<String, ObjectStorageProviderFactory> factories;
        private final ConcurrentHashMap<String, CachedProvider> providers = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<String, RetiredProvider> retired = new ConcurrentHashMap<>();
        private final ScheduledExecutorService closer;

        LocationAwareRegistry(StorageLocationCatalog locations, List<ObjectStorageProviderFactory> factoryList) {
            this.locations = locations;
            Map<String, ObjectStorageProviderFactory> map = new HashMap<>();
            for (ObjectStorageProviderFactory f : factoryList) {
                String kind = normalize(f.descriptor().providerKind());
                if (map.put(kind, f) != null) throw new IllegalStateException("duplicate storage adapter: " + kind);
            }
            this.factories = Map.copyOf(map);
            this.closer = Executors.newSingleThreadScheduledExecutor(task -> {
                Thread thread = new Thread(task, "euframe-storage-closer");
                thread.setDaemon(true);
                return thread;
            });
        }

        @Override
        public ObjectStorageProvider active() {
            StorageLocationDefinition location = locations.defaultUploadLocation().orElseThrow(() ->
                    new ObjectStorageException(ObjectStorageException.ErrorKind.CONFIGURATION, "未配置默认上传存储位置"));
            return provider(location);
        }

        @Override
        public ObjectStorageProvider require(String locationCode) {
            StorageLocationDefinition location = locations.findAny(locationCode).orElseThrow(() ->
                    new ObjectStorageException(ObjectStorageException.ErrorKind.CONFIGURATION, "存储位置不可用：" + locationCode));
            return provider(location);
        }

        @Override
        public List<ObjectStorageProvider> all() {
            return locations.allEnabled().stream().map(this::provider).toList();
        }

        private ObjectStorageProvider provider(StorageLocationDefinition location) {
            CachedProvider current = providers.get(location.locationCode());
            if (current != null && current.updatedAt().equals(location.updatedAt())) return current.provider();

            // 锁外创建：工厂初始化可能包含网络 I/O，不能阻塞其他线程的缓存读取。
            ObjectStorageProvider created = create(location);
            AtomicReference<ObjectStorageProvider> winner = new AtomicReference<>(created);
            providers.compute(location.locationCode(), (code, existing) -> {
                if (existing != null && existing.updatedAt().equals(location.updatedAt())) {
                    winner.set(existing.provider()); // 并发竞态的赢家已入驻，复用它。
                    return existing;
                }
                return new CachedProvider(location.updatedAt(), created);
            });
            ObjectStorageProvider chosen = winner.get();
            if (chosen != created) {
                // 输掉了竞态：自己的实例从未发布，可安全立即关闭。
                closeQuietly(created, "unused-race-creation");
            } else if (current != null && current.provider() != chosen) {
                retire(current.provider(), location.locationCode());
            }
            return chosen;
        }

        private ObjectStorageProvider create(StorageLocationDefinition location) {
            ObjectStorageProviderFactory factory = factories.get(normalize(location.providerKind()));
            if (factory == null) throw new ObjectStorageException(ObjectStorageException.ErrorKind.CONFIGURATION,
                    "未安装存储适配器：" + location.providerKind());
            return factory.create(location);
        }

        /** 旧 provider 进入宽限期后异步关闭；宽限期内注册表关闭则立即执行。 */
        private void retire(ObjectStorageProvider provider, String locationCode) {
            RetiredProvider entry = new RetiredProvider(provider, Instant.now().plus(CLOSE_GRACE));
            retired.merge(locationCode, entry, (a, b) -> a); // 已有待关闭项时保留最早的。
            closer.schedule(() -> {
                RetiredProvider pending = retired.remove(locationCode);
                if (pending != null) closeQuietly(pending.provider(), "grace-elapsed:" + locationCode);
            }, CLOSE_GRACE.toMillis(), TimeUnit.MILLISECONDS);
            log.info("Storage provider retired for location {}; closes after grace {}", locationCode, CLOSE_GRACE);
        }

        @Override
        public void close() {
            closer.shutdownNow();
            retired.values().forEach(p -> closeQuietly(p.provider(), "registry-close"));
            retired.clear();
            providers.values().forEach(p -> closeQuietly(p.provider(), "registry-close"));
            providers.clear();
        }

        private static void closeQuietly(ObjectStorageProvider provider, String reason) {
            if (provider instanceof AutoCloseable closeable) {
                try {
                    closeable.close();
                } catch (Exception exception) {
                    log.warn("Failed to close storage provider ({}): {}", reason, exception.getMessage());
                }
            }
        }

        private static String normalize(String value) {
            return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        }

        private record CachedProvider(Instant updatedAt, ObjectStorageProvider provider) {}

        private record RetiredProvider(ObjectStorageProvider provider, Instant closeAt) {}
    }
}
