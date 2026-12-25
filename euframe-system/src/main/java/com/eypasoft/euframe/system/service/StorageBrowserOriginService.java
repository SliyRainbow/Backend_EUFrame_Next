package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.common.utils.BrowserOrigin;
import com.eypasoft.euframe.objectstorage.DeliveryMode;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderFactory;
import com.eypasoft.euframe.objectstorage.StorageAdapterRegistry;
import com.eypasoft.euframe.objectstorage.StorageLocationCatalog;
import com.eypasoft.euframe.objectstorage.StorageLocationDefinition;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Origins the browser connects to directly, for the site's content security policy (connect-src): the gateway of
 * gateway-delivered locations, plus what the adapter names (an S3 endpoint takes direct part uploads and serves
 * presigned reads). Same-site delivery paths such as /media need nothing. Players fetch subtitles and lyrics by
 * following the content address to these origins, so a location missing here breaks them silently.
 */
@Slf4j
@Service
public class StorageBrowserOriginService {

    private final StorageLocationCatalog locations;
    private final StorageAdapterRegistry adapters;

    public StorageBrowserOriginService(StorageLocationCatalog locations, StorageAdapterRegistry adapters) {
        this.locations = locations;
        this.adapters = adapters;
    }

    public List<String> browserOrigins() {
        Set<String> origins = new TreeSet<>();
        for (StorageLocationDefinition location : locations.allEnabledWithoutSecrets()) {
            if (location.deliveryMode() == DeliveryMode.WORKER_GATEWAY) {
                BrowserOrigin.of(location.deliveryBaseUrl()).ifPresent(origins::add);
            }
            Optional<ObjectStorageProviderFactory> adapter = adapters.find(location.providerKind());
            if (adapter.isEmpty()) continue;
            try {
                adapter.get().browserEndpoints(location).forEach(endpoint ->
                        BrowserOrigin.of(endpoint.toString()).ifPresent(origins::add));
            } catch (RuntimeException incomplete) {
                // 一个位置的配置残缺只少列它自己的来源，不连累其余位置
                log.warn("Storage location {} names no browser endpoints: {}", location.locationCode(),
                        incomplete.getClass().getSimpleName());
            }
        }
        return List.copyOf(origins);
    }
}
