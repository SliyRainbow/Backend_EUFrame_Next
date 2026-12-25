package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.objectstorage.DeliveryMode;
import com.eypasoft.euframe.objectstorage.StorageLocationCatalog;
import com.eypasoft.euframe.objectstorage.StorageLocationDefinition;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StorageBrowserOriginServiceTest {

    private final StorageLocationCatalog catalog = mock(StorageLocationCatalog.class);
    private final StorageBrowserOriginService service =
            new StorageBrowserOriginService(catalog, TestStorageAdapters.registry());

    @Test
    void listsTheOriginsBrowsersConnectToDirectly() {
        when(catalog.allEnabledWithoutSecrets()).thenReturn(List.of(
                location("r2-legacy", "gateway-only", DeliveryMode.WORKER_GATEWAY, "https://File.example.test/media/",
                        Map.of("bucket", "media")),
                // 开发机经站内路径 /media 访问网关，同源不用列
                location("dev-gateway", "gateway-only", DeliveryMode.WORKER_GATEWAY, "/media", Map.of("bucket", "media")),
                location("r2-primary", "direct", DeliveryMode.WORKER_GATEWAY, "https://file.example.test",
                        Map.of("endpoint", "https://acct.r2.example.test/")),
                location("minio", "direct", DeliveryMode.PROVIDER_PRESIGN, "", Map.of("endpoint", "http://localhost:9000")),
                location("plain-http", "direct", DeliveryMode.PROVIDER_PRESIGN, "",
                        Map.of("endpoint", "http://storage.example.test")),
                location("incomplete", "direct", DeliveryMode.PROVIDER_PRESIGN, "", Map.of()),
                location("retired-adapter", "removed", DeliveryMode.PROVIDER_PRESIGN, "", Map.of())));

        assertThat(service.browserOrigins()).containsExactly(
                "http://localhost:9000", "https://acct.r2.example.test", "https://file.example.test");
    }

    private static StorageLocationDefinition location(String code, String kind, DeliveryMode delivery,
                                                      String deliveryBaseUrl, Map<String, String> settings) {
        return new StorageLocationDefinition(code, code, kind, true, false, delivery, deliveryBaseUrl, settings, Map.of(),
                Instant.EPOCH);
    }
}
