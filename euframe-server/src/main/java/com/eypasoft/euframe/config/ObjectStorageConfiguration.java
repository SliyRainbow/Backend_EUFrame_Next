package com.eypasoft.euframe.config;

import com.eypasoft.euframe.objectstorage.ObjectStorageException;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderFactory;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderRegistry;
import com.eypasoft.euframe.objectstorage.StorageAdapterRegistry;
import com.eypasoft.euframe.objectstorage.StorageLocationCatalog;
import com.eypasoft.euframe.objectstorage.StorageLocationDefinition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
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

    /** Every adapter plugin on the classpath, by provider kind; shared by the registry and the admin console. */
    @Bean
    StorageAdapterRegistry storageAdapterRegistry(List<ObjectStorageProviderFactory> factories) {
        return new StorageAdapterRegistry(factories);
    }

    @Bean
    ObjectStorageProviderRegistry objectStorageProviderRegistry(
            StorageLocationCatalog locations, StorageAdapterRegistry adapters) {
        return new LocationAwareRegistry(locations, adapters);
    }

    /**
     * 存储客户端缓存及配置更新后的资源回收。
     *
     * <p>厂商初始化在映射锁外执行，按配置版本决定保留的实例。
     * 替换后的客户端延迟关闭以保护在途请求；应用关闭时统一释放活跃和待回收实例。</p>
     */
    static final class LocationAwareRegistry implements ObjectStorageProviderRegistry, AutoCloseable {
        private static final Logger log = LoggerFactory.getLogger(LocationAwareRegistry.class);
        /** 在途请求完成宽限期；超过该时间的旧客户端视为泄漏引用，放弃等待。 */
        private static final Duration CLOSE_GRACE = Duration.ofMinutes(5);

        private final StorageLocationCatalog locations;
        private final StorageAdapterRegistry adapters;
        private final ConcurrentHashMap<String, CachedProvider> providers = new ConcurrentHashMap<>();
        private final Set<RetiredProvider> retired = ConcurrentHashMap.newKeySet();
        private final ScheduledExecutorService closer;
        private final Object lifecycle = new Object();
        private volatile boolean closed;

        LocationAwareRegistry(StorageLocationCatalog locations, StorageAdapterRegistry adapters) {
            this.locations = locations;
            this.adapters = adapters;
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

        @Override
        public List<String> recoveryLocationCodes() {
            return locations.allLocationCodes();
        }

        private ObjectStorageProvider provider(StorageLocationDefinition location) {
            if (closed) throw new IllegalStateException("Storage registry is closed");
            CachedProvider current = providers.get(location.locationCode());
            if (current != null && current.updatedAt().equals(location.updatedAt())) return current.provider();

            // 锁外创建：工厂初始化可能包含网络 I/O，不能阻塞其他线程的缓存读取。
            ObjectStorageProvider created = create(location);
            AtomicReference<ObjectStorageProvider> winner = new AtomicReference<>(created);
            boolean rejected;
            synchronized (lifecycle) {
                rejected = closed;
                if (!rejected) {
                    providers.compute(location.locationCode(), (code, existing) -> {
                        if (existing != null && !existing.updatedAt().isBefore(location.updatedAt())) {
                            winner.set(existing.provider());
                            return existing;
                        }
                        if (existing != null) retire(existing.provider(), location.locationCode());
                        return new CachedProvider(location.updatedAt(), created);
                    });
                }
            }
            if (rejected) {
                closeQuietly(created, "registry-closed-during-creation");
                throw new IllegalStateException("Storage registry is closed");
            }
            ObjectStorageProvider chosen = winner.get();
            if (chosen != created) {
                // 输掉了竞态：自己的实例从未发布，可安全立即关闭。
                closeQuietly(created, "unused-race-creation");
            }
            return chosen;
        }

        private ObjectStorageProvider create(StorageLocationDefinition location) {
            ObjectStorageProviderFactory factory = adapters.find(location.providerKind()).orElseThrow(() ->
                    new ObjectStorageException(ObjectStorageException.ErrorKind.CONFIGURATION,
                            "未安装存储适配器：" + location.providerKind()));
            return factory.create(location);
        }

        /** 旧 provider 进入宽限期后异步关闭；宽限期内注册表关闭则立即执行。 */
        private void retire(ObjectStorageProvider provider, String locationCode) {
            RetiredProvider entry = new RetiredProvider(provider, Instant.now().plus(CLOSE_GRACE));
            retired.add(entry);
            closer.schedule(() -> {
                if (retired.remove(entry)) closeQuietly(entry.provider(), "grace-elapsed:" + locationCode);
            }, CLOSE_GRACE.toMillis(), TimeUnit.MILLISECONDS);
            log.info("Storage provider retired for location {}; closes after grace {}", locationCode, CLOSE_GRACE);
        }

        @Override
        public void close() {
            List<ObjectStorageProvider> remaining = new ArrayList<>();
            synchronized (lifecycle) {
                if (closed) return;
                closed = true;
                closer.shutdownNow();
                for (var entry : retired) if (retired.remove(entry)) remaining.add(entry.provider());
                providers.values().forEach(p -> remaining.add(p.provider()));
                providers.clear();
            }
            remaining.forEach(p -> closeQuietly(p, "registry-close"));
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

        private record CachedProvider(Instant updatedAt, ObjectStorageProvider provider) {}

        private record RetiredProvider(ObjectStorageProvider provider, Instant closeAt) {}
    }
}
