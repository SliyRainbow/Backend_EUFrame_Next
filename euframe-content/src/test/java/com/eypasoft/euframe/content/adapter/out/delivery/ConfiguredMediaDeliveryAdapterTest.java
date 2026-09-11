package com.eypasoft.euframe.content.adapter.out.delivery;

import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.content.domain.model.MediaAssetStatus;
import com.eypasoft.euframe.content.domain.model.MediaKind;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderRegistry;
import com.eypasoft.euframe.objectstorage.ProviderDescriptor;
import com.eypasoft.euframe.objectstorage.ReadGrant;
import com.eypasoft.euframe.objectstorage.ReadGrantCommand;
import com.eypasoft.euframe.objectstorage.StorageCapability;
import com.eypasoft.euframe.objectstorage.StorageConstraints;
import com.eypasoft.euframe.objectstorage.StorageLocationCatalog;
import com.eypasoft.euframe.objectstorage.StorageLocationDefinition;
import com.eypasoft.euframe.objectstorage.UploadStrategy;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ConfiguredMediaDeliveryAdapterTest {

    private static final Instant NOW = Instant.parse("2026-08-06T00:00:00Z");

    @Test
    void signsOneHourInlineProviderReadGrantForBoundProvider() {
        ObjectStorageProviderRegistry providers = mock(ObjectStorageProviderRegistry.class);
        ObjectStorageProvider provider = provider(Set.of(StorageCapability.TEMPORARY_READ_URL));
        MediaAsset asset = asset("s3", null);
        when(providers.require("s3")).thenReturn(provider);
        when(provider.createReadGrant(org.mockito.ArgumentMatchers.any())).thenReturn(
                new ReadGrant("https://s3.example.test/signed", NOW.plusSeconds(3600)));

        var grant = adapter(providers, locations("provider-presign", "")).preview(asset);

        assertEquals("https://s3.example.test/signed", grant.url());
        ArgumentCaptor<ReadGrantCommand> command = ArgumentCaptor.forClass(ReadGrantCommand.class);
        verify(provider).createReadGrant(command.capture());
        assertEquals(ReadGrantCommand.Disposition.INLINE, command.getValue().disposition());
        assertEquals(Duration.ofHours(1), command.getValue().ttl());
        assertEquals(asset.storageKey(), command.getValue().object().storageKey());
    }

    @Test
    void signsFiveMinuteAttachmentProviderReadGrant() {
        ObjectStorageProviderRegistry providers = mock(ObjectStorageProviderRegistry.class);
        ObjectStorageProvider provider = provider(Set.of(StorageCapability.TEMPORARY_READ_URL));
        MediaAsset asset = asset("123pan", "123456");
        when(providers.require("123pan")).thenReturn(provider);
        when(provider.createReadGrant(org.mockito.ArgumentMatchers.any())).thenReturn(
                new ReadGrant("https://pan.example.test/signed", NOW.plusSeconds(300)));

        adapter(providers, locations("provider-presign", "")).download(asset);

        ArgumentCaptor<ReadGrantCommand> command = ArgumentCaptor.forClass(ReadGrantCommand.class);
        verify(provider).createReadGrant(command.capture());
        assertEquals(ReadGrantCommand.Disposition.ATTACHMENT, command.getValue().disposition());
        assertEquals(Duration.ofMinutes(5), command.getValue().ttl());
        assertEquals("123456", command.getValue().object().providerObjectId());
    }

    @Test
    void keepsLocalAndLegacyAssetsOnCompatibleUrls() {
        ObjectStorageProviderRegistry providers = mock(ObjectStorageProviderRegistry.class);
        ConfiguredMediaDeliveryAdapter adapter = adapter(providers, locations("application-stream", ""));

        assertEquals("/api/content/media-assets/55/content", adapter.publicUrl(asset("LOCAL", null)));
        assertEquals("/api/content/media-assets/55/content?disposition=attachment",
                adapter.download(asset("local", null)).url());
        assertEquals("https://legacy.example.test/video.mp4",
                adapter.publicUrl(asset("LEGACY_REMOTE", null, "https://legacy.example.test/video.mp4")));
    }

    @Test
    void refusesWorkerGatewayForNonS3ObjectProvider() {
        ObjectStorageProviderRegistry providers = mock(ObjectStorageProviderRegistry.class);
        ObjectStorageProvider provider = provider(Set.of(StorageCapability.TEMPORARY_READ_URL));
        when(providers.require("123pan")).thenReturn(provider);

        assertThrows(IllegalStateException.class, () -> adapter(
                providers, locations("worker-gateway", "https://bucket.example.test"))
                .preview(asset("123pan", "123456")));
    }

    private static ConfiguredMediaDeliveryAdapter adapter(
            ObjectStorageProviderRegistry providers,
            StorageLocationCatalog locations
    ) {
        return new ConfiguredMediaDeliveryAdapter(
                providers, locations, false, new ObjectMapper(), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static StorageLocationCatalog locations(String deliveryMode, String gatewayBaseUrl) {
        StorageLocationCatalog locations = mock(StorageLocationCatalog.class);
        when(locations.findAny(anyString())).thenAnswer(invocation -> java.util.Optional.of(
                new StorageLocationDefinition(
                        invocation.getArgument(0), "Test location", "test", true, true,
                        deliveryMode, gatewayBaseUrl,
                        Map.of("workerGatewayAudience", "bucket.example.test", "workerGatewayKeyId", "v1"),
                        Map.of("workerGatewayTokenSecret",
                                java.util.Base64.getEncoder().encodeToString(new byte[32])),
                        NOW)));
        return locations;
    }

    private static ObjectStorageProvider provider(Set<StorageCapability> capabilities) {
        ObjectStorageProvider provider = mock(ObjectStorageProvider.class);
        when(provider.describe()).thenReturn(new ProviderDescriptor(
                "test", "bucket", UploadStrategy.PROXY_MULTIPART, capabilities,
                new StorageConstraints(1024, 1, 1024, 1, 1,
                        Duration.ofMinutes(5), Duration.ofHours(1))));
        return provider;
    }

    private static MediaAsset asset(String provider, String providerObjectId) {
        return asset(provider, providerObjectId, "content/9/video.mp4");
    }

    private static MediaAsset asset(String provider, String providerObjectId, String storageKey) {
        return new MediaAsset(
                55, 9, provider, "bucket", storageKey, providerObjectId, "video.mp4",
                MediaKind.VIDEO, "video/mp4", 100, "a".repeat(64), null, null, 1000L,
                MediaAssetStatus.READY, Map.of(), NOW, NOW, 0
        );
    }
}
