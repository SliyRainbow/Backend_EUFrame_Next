package com.eypasoft.euframe.content.adapter.out.delivery;

import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort.BrowserSession;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.content.api.model.MediaAssetStatus;
import com.eypasoft.euframe.content.api.model.MediaKind;
import com.eypasoft.euframe.objectstorage.DeliveryMode;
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
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ConfiguredMediaDeliveryAdapterTest {

    private static final Instant NOW = Instant.parse("2026-08-06T00:00:30Z");
    private static final BrowserSession SESSION = new BrowserSession("sZ0wJ8m2Qy3vX1tK7pL4nR9cF6hD5bG2aE8uW0iO3yT");

    @Test
    void signsOneHourInlineProviderReadGrantForBoundProvider() {
        ObjectStorageProviderRegistry providers = mock(ObjectStorageProviderRegistry.class);
        ObjectStorageProvider provider = provider(Set.of(StorageCapability.TEMPORARY_READ_URL));
        MediaAsset asset = asset("s3", null, MediaKind.VIDEO);
        when(providers.require("s3")).thenReturn(provider);
        when(provider.createReadGrant(org.mockito.ArgumentMatchers.any())).thenReturn(
                new ReadGrant("https://s3.example.test/signed", NOW.plusSeconds(600)));

        StorageLocationCatalog catalog = locations(DeliveryMode.PROVIDER_PRESIGN, "");
        var grant = adapter(providers, catalog).directRead(asset, MediaDeliveryPort.Disposition.INLINE).orElseThrow();

        assertEquals("https://s3.example.test/signed", grant.url());
        verify(catalog, org.mockito.Mockito.times(1)).findAny("s3");
        verify(providers, org.mockito.Mockito.times(1)).require("s3");
        ArgumentCaptor<ReadGrantCommand> command = ArgumentCaptor.forClass(ReadGrantCommand.class);
        verify(provider).createReadGrant(command.capture());
        assertEquals(ReadGrantCommand.Disposition.INLINE, command.getValue().disposition());
        assertEquals(Duration.ofMinutes(10), command.getValue().ttl());
        assertEquals(asset.storageKey(), command.getValue().object().storageKey());
    }

    @Test
    void signsFiveMinuteAttachmentProviderReadGrant() {
        ObjectStorageProviderRegistry providers = mock(ObjectStorageProviderRegistry.class);
        ObjectStorageProvider provider = provider(Set.of(StorageCapability.TEMPORARY_READ_URL));
        when(providers.require("fixture-vendor")).thenReturn(provider);
        when(provider.createReadGrant(org.mockito.ArgumentMatchers.any())).thenReturn(
                new ReadGrant("https://pan.example.test/signed", NOW.plusSeconds(300)));

        adapter(providers, locations(DeliveryMode.PROVIDER_PRESIGN, ""))
                .directRead(asset("fixture-vendor", "123456", MediaKind.VIDEO), MediaDeliveryPort.Disposition.ATTACHMENT).orElseThrow();

        ArgumentCaptor<ReadGrantCommand> command = ArgumentCaptor.forClass(ReadGrantCommand.class);
        verify(provider).createReadGrant(command.capture());
        assertEquals(ReadGrantCommand.Disposition.ATTACHMENT, command.getValue().disposition());
        assertEquals(Duration.ofMinutes(10), command.getValue().ttl());
        assertEquals("123456", command.getValue().object().providerObjectId());
    }

    @Test
    void keepsLocalAndLegacyAssetsOnCompatibleUrls() {
        ObjectStorageProviderRegistry providers = mock(ObjectStorageProviderRegistry.class);
        ConfiguredMediaDeliveryAdapter adapter = adapter(providers, locations(DeliveryMode.APPLICATION_STREAM, ""));
        var disk = provider(Set.of(StorageCapability.LOCAL_BYTES));
        when(providers.require("local")).thenReturn(disk);

        assertEquals("/api/v1/media/55/content", adapter.publicUrl(asset("LOCAL", null, MediaKind.VIDEO)));
        assertTrue(adapter.directRead(asset("local", null, MediaKind.VIDEO), MediaDeliveryPort.Disposition.ATTACHMENT).isEmpty());
        assertFalse(adapter.deliversThroughGateway(asset("local", null, MediaKind.VIDEO)));
        MediaAsset outside = asset("legacy-remote", null, MediaKind.IMAGE, "https://legacy.example.test/a.png");
        assertEquals("https://legacy.example.test/a.png", adapter.publicUrl(outside));
        assertFalse(adapter.deliversThroughGateway(outside));
    }

    @Test
    void gatewayAssetsPreviewAtTheSiteAddressWhichChecksEveryRequest() {
        ObjectStorageProviderRegistry providers = mock(ObjectStorageProviderRegistry.class);
        ConfiguredMediaDeliveryAdapter adapter = adapter(providers, locations(DeliveryMode.WORKER_GATEWAY, "https://file.example.test"));
        MediaAsset image = asset("r2-legacy", null, MediaKind.IMAGE);

        assertTrue(adapter.deliversThroughGateway(image));
        assertTrue(adapter.directRead(image, MediaDeliveryPort.Disposition.INLINE).isEmpty());
        assertEquals("/api/v1/media/55/content", adapter.publicUrl(image));
        // Signing needs no storage credential: the Worker reads the bucket itself.
        adapter.gatewayLink(image, MediaDeliveryPort.Disposition.INLINE, SESSION, MediaDeliveryPort.Exposure.PUBLIC);
        verifyNoInteractions(providers);
    }

    @Test
    void gatewayLinksLiveLongForPlayersAndForWhatAnyoneMaySeeAndShortForTheRest() {
        ConfiguredMediaDeliveryAdapter adapter = adapter(mock(ObjectStorageProviderRegistry.class),
                locations(DeliveryMode.WORKER_GATEWAY, "https://file.example.test"));

        MediaDeliveryPort.AccessGrant publicPicture = adapter.gatewayLink(asset("r2-legacy", null, MediaKind.IMAGE),
                MediaDeliveryPort.Disposition.INLINE, SESSION, MediaDeliveryPort.Exposure.PUBLIC);
        assertTrue(publicPicture.url().startsWith("https://file.example.test/v2/o/"));
        assertLifetimeBetween(publicPicture, Duration.ofHours(6), Duration.ofHours(7));

        MediaDeliveryPort.AccessGrant restrictedPicture = adapter.gatewayLink(asset("r2-legacy", null, MediaKind.IMAGE),
                MediaDeliveryPort.Disposition.INLINE, SESSION, MediaDeliveryPort.Exposure.RESTRICTED);
        assertLifetimeBetween(restrictedPicture, Duration.ofMinutes(20), Duration.ofMinutes(30));

        // A player asks the same link for more ranges for as long as the film plays, whoever may see it.
        MediaDeliveryPort.AccessGrant film = adapter.gatewayLink(asset("r2-legacy", null, MediaKind.VIDEO),
                MediaDeliveryPort.Disposition.INLINE, SESSION, MediaDeliveryPort.Exposure.RESTRICTED);
        assertLifetimeBetween(film, Duration.ofMinutes(20), Duration.ofMinutes(30));

        MediaDeliveryPort.AccessGrant download = adapter.gatewayLink(asset("r2-legacy", null, MediaKind.VIDEO),
                MediaDeliveryPort.Disposition.ATTACHMENT, SESSION, MediaDeliveryPort.Exposure.PUBLIC);
        assertEquals(NOW.plus(Duration.ofMinutes(30)), download.expiresAt());
        assertTrue(download.url().contains("&d=1&n=" + Base64.getUrlEncoder().withoutPadding()
                .encodeToString("video.mp4".getBytes(java.nio.charset.StandardCharsets.UTF_8))));
    }

    @Test
    void refusesGatewayLinksForProviderIdsAndForOtherDeliveryModes() {
        ObjectStorageProviderRegistry providers = mock(ObjectStorageProviderRegistry.class);
        assertThrows(IllegalStateException.class, () -> adapter(providers, locations(DeliveryMode.WORKER_GATEWAY, "https://file.example.test"))
                .gatewayLink(asset("fixture-vendor", "123456", MediaKind.VIDEO), MediaDeliveryPort.Disposition.INLINE, SESSION,
                        MediaDeliveryPort.Exposure.PUBLIC));
        assertThrows(IllegalStateException.class, () -> adapter(providers, locations(DeliveryMode.APPLICATION_STREAM, ""))
                .gatewayLink(asset("local", null, MediaKind.VIDEO), MediaDeliveryPort.Disposition.INLINE, SESSION,
                        MediaDeliveryPort.Exposure.PUBLIC));
    }

    @Test
    void theSessionCookieGoesOnTheDomainTheSiteSharesWithItsGateways() {
        StorageLocationCatalog gateway = enabled(gatewayLocation("https://file.eqmemory.cn"));
        assertEquals(Optional.of("eqmemory.cn"), adapter(gateway, "https://eqmemory.cn").sessionCookieDomain());
        assertEquals(Optional.of("eqmemory.cn"), adapter(gateway, "https://next.eqmemory.cn").sessionCookieDomain());

        assertEquals(Optional.of("eqmemory.cn"), adapter(gateway, "https://nextdev.eqmemory.cn").sessionCookieDomain());
        // A gateway of another site never gets the cookie; neither does a site without an address.
        assertEquals(Optional.empty(), adapter(gateway, "https://example.org").sessionCookieDomain());
        assertEquals(Optional.empty(), adapter(gateway, "").sessionCookieDomain());
    }

    @Test
    void theCookieDomainIsWorkedOutAgainOnlyAfterAMinute() {
        StorageLocationCatalog gateway = enabled(gatewayLocation("https://file.eqmemory.cn"));
        MutableClock clock = new MutableClock(NOW);
        ConfiguredMediaDeliveryAdapter adapter = new ConfiguredMediaDeliveryAdapter(
                mock(ObjectStorageProviderRegistry.class), gateway, () -> "https://eqmemory.cn", false, clock);

        adapter.sessionCookieDomain();
        clock.now = NOW.plusSeconds(59);
        adapter.sessionCookieDomain();
        verify(gateway, org.mockito.Mockito.times(1)).allEnabled();

        clock.now = NOW.plusSeconds(60);
        assertEquals(Optional.of("eqmemory.cn"), adapter.sessionCookieDomain());
        verify(gateway, org.mockito.Mockito.times(2)).allEnabled();
    }

    private static ConfiguredMediaDeliveryAdapter adapter(StorageLocationCatalog locations, String siteUrl) {
        return new ConfiguredMediaDeliveryAdapter(mock(ObjectStorageProviderRegistry.class), locations, () -> siteUrl,
                false, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static StorageLocationCatalog enabled(StorageLocationDefinition... definitions) {
        StorageLocationCatalog locations = mock(StorageLocationCatalog.class);
        when(locations.allEnabled()).thenReturn(java.util.List.of(definitions));
        return locations;
    }

    private static StorageLocationDefinition gatewayLocation(String baseUrl) {
        return new StorageLocationDefinition("r2-legacy", "Gateway", "s3", true, false, DeliveryMode.WORKER_GATEWAY, baseUrl,
                Map.of("workerGatewayAudience", "file.eqmemory.cn"), Map.of(), NOW);
    }

    private static final class MutableClock extends Clock {
        private Instant now;

        private MutableClock(Instant now) {
            this.now = now;
        }

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private static void assertLifetimeBetween(MediaDeliveryPort.AccessGrant grant, Duration minimum, Duration maximum) {
        Duration lifetime = Duration.between(NOW, grant.expiresAt());
        assertTrue(lifetime.compareTo(minimum) >= 0 && lifetime.compareTo(maximum) <= 0, "lifetime " + lifetime);
    }

    private static ConfiguredMediaDeliveryAdapter adapter(
            ObjectStorageProviderRegistry providers,
            StorageLocationCatalog locations
    ) {
        return new ConfiguredMediaDeliveryAdapter(providers, locations, false, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static StorageLocationCatalog locations(DeliveryMode deliveryMode, String gatewayBaseUrl) {
        StorageLocationCatalog locations = mock(StorageLocationCatalog.class);
        when(locations.findAny(anyString())).thenAnswer(invocation -> Optional.of(
                new StorageLocationDefinition(
                        invocation.getArgument(0), "Test location", "test", true, false,
                        deliveryMode, gatewayBaseUrl,
                        Map.of("workerGatewayAudience", "file.example.test", "workerGatewayKeyId", "k1"),
                        Map.of("workerGatewayTokenSecret", Base64.getEncoder().encodeToString(new byte[32])),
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

    private static MediaAsset asset(String provider, String providerObjectId, MediaKind kind) {
        return asset(provider, providerObjectId, kind, "uploads/9/video.mp4");
    }

    private static MediaAsset asset(String provider, String providerObjectId, MediaKind kind, String storageKey) {
        return new MediaAsset(
                55, 9, provider, "bucket", storageKey, providerObjectId, "video.mp4",
                kind, kind == MediaKind.IMAGE ? "image/png" : "video/mp4", 100, "a".repeat(64), null, null, 1000L,
                MediaAssetStatus.READY, Map.of(), NOW, NOW, 0
        );
    }
}
