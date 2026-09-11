package com.eypasoft.euframe.config;

import com.eypasoft.euframe.objectstorage.*;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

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

    static final class LocationAwareRegistry implements ObjectStorageProviderRegistry, AutoCloseable {
        private final StorageLocationCatalog locations;
        private final Map<String,ObjectStorageProviderFactory> factories;
        private final Map<String,CachedProvider> providers = new ConcurrentHashMap<>();

        LocationAwareRegistry(StorageLocationCatalog locations, List<ObjectStorageProviderFactory> factoryList) {
            this.locations = locations;
            Map<String,ObjectStorageProviderFactory> map = new HashMap<>();
            for (ObjectStorageProviderFactory f : factoryList) {
                String kind = normalize(f.descriptor().providerKind());
                if (map.put(kind, f) != null) throw new IllegalStateException("duplicate storage adapter: " + kind);
            }
            factories = Map.copyOf(map);
        }

        @Override public ObjectStorageProvider active() {
            StorageLocationDefinition location = locations.defaultUploadLocation().orElseThrow(() ->
                    new ObjectStorageException(ObjectStorageException.ErrorKind.CONFIGURATION, "未配置默认上传存储位置"));
            return provider(location);
        }
        @Override public ObjectStorageProvider require(String locationCode) {
            StorageLocationDefinition location = locations.findAny(locationCode).orElseThrow(() ->
                    new ObjectStorageException(ObjectStorageException.ErrorKind.CONFIGURATION, "存储位置不可用：" + locationCode));
            return provider(location);
        }
        @Override public List<ObjectStorageProvider> all() {
            return locations.allEnabled().stream().map(this::provider).toList();
        }
        private ObjectStorageProvider provider(StorageLocationDefinition location) {
            return providers.compute(location.locationCode(), (code, current) -> {
                if (current != null && current.updatedAt.equals(location.updatedAt())) return current;
                ObjectStorageProviderFactory factory = factories.get(normalize(location.providerKind()));
                if (factory == null) throw new ObjectStorageException(ObjectStorageException.ErrorKind.CONFIGURATION,
                        "未安装存储适配器：" + location.providerKind());
                ObjectStorageProvider created = factory.create(location);
                close(current == null ? null : current.provider);
                return new CachedProvider(location.updatedAt(), created);
            }).provider;
        }
        @Override public void close() { providers.values().forEach(p -> close(p.provider)); providers.clear(); }
        private static void close(ObjectStorageProvider p){if(p instanceof AutoCloseable c)try{c.close();}catch(Exception ignored){}}
        private static String normalize(String v){return v==null?"":v.trim().toLowerCase(Locale.ROOT);}
        private record CachedProvider(java.time.Instant updatedAt,ObjectStorageProvider provider){}
    }
}
