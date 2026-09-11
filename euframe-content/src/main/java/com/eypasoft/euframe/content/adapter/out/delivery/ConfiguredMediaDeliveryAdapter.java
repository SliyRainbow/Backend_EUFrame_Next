package com.eypasoft.euframe.content.adapter.out.delivery;

import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderRegistry;
import com.eypasoft.euframe.objectstorage.ReadGrant;
import com.eypasoft.euframe.objectstorage.ReadGrantCommand;
import com.eypasoft.euframe.objectstorage.StorageCapability;
import com.eypasoft.euframe.objectstorage.StorageObjectRef;
import com.eypasoft.euframe.objectstorage.StorageLocationCatalog;
import com.eypasoft.euframe.objectstorage.StorageLocationDefinition;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;

@Component
public class ConfiguredMediaDeliveryAdapter implements MediaDeliveryPort {

    private static final Duration PREVIEW_TTL = Duration.ofHours(1);
    private static final Duration DOWNLOAD_TTL = Duration.ofMinutes(5);
    private static final Duration CONTROLLED_URL_LIFETIME = Duration.ofHours(1);

    private final ObjectStorageProviderRegistry storageProviders;
    private final StorageLocationCatalog locations;
    private final boolean production;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public ConfiguredMediaDeliveryAdapter(
            ObjectStorageProviderRegistry storageProviders,
            StorageLocationCatalog locations,
            Environment environment,
            ObjectMapper objectMapper
    ) {
        this(storageProviders, locations,
                Arrays.stream(environment.getActiveProfiles())
                        .anyMatch(profile -> "prod".equals(profile) || "preview".equals(profile)),
                objectMapper, Clock.systemUTC());
    }

    ConfiguredMediaDeliveryAdapter(
            ObjectStorageProviderRegistry storageProviders,
            StorageLocationCatalog locations,
            boolean production,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.storageProviders = storageProviders;
        this.locations = locations;
        this.production = production;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Override
    public AccessGrant issueAccess(MediaAsset asset, Disposition disposition) {
        if (isLegacyRemote(asset)) {
            return new AccessGrant(asset.storageKey(), clock.instant().plus(ttl(disposition)));
        }
        StorageLocationDefinition location = locations.findAny(asset.storageProvider()).orElseThrow(() ->
                new IllegalStateException("Storage location is unavailable: " + asset.storageProvider()));
        return switch (normalize(location.deliveryMode())) {
            case "application-stream" -> controlledContentUrl(asset, disposition);
            case "provider-presign" -> providerReadGrant(asset, disposition);
            case "worker-gateway" -> workerGatewayGrant(asset, disposition, location);
            default -> throw new IllegalStateException("Unsupported media delivery mode: " + location.deliveryMode());
        };
    }

    private AccessGrant providerReadGrant(MediaAsset asset, Disposition disposition) {
        ObjectStorageProvider provider = provider(asset);
        if (!provider.describe().supports(StorageCapability.TEMPORARY_READ_URL)) {
            throw new IllegalStateException("Storage provider does not support temporary media access: "
                    + provider.describe().providerId());
        }
        ReadGrant grant = provider.createReadGrant(new ReadGrantCommand(
                objectReference(asset),
                disposition == Disposition.ATTACHMENT
                        ? ReadGrantCommand.Disposition.ATTACHMENT : ReadGrantCommand.Disposition.INLINE,
                asset.originalFilename(),
                ttl(disposition)
        ));
        return new AccessGrant(grant.url(), grant.expiresAt());
    }

    private AccessGrant workerGatewayGrant(MediaAsset asset, Disposition disposition, StorageLocationDefinition location) {
        ObjectStorageProvider provider = provider(asset);
        Set<StorageCapability> capabilities = provider.describe().capabilities();
        if (!capabilities.contains(StorageCapability.RANGE_READ)
                || !capabilities.contains(StorageCapability.TEMPORARY_READ_URL)
                || asset.providerObjectId() != null) {
            throw new IllegalStateException("Worker gateway delivery requires an S3-compatible object provider");
        }
        return new WorkerGatewaySigner(
                location.deliveryBaseUrl(), required(location.settings(), "workerGatewayAudience"),
                value(location.settings(), "workerGatewayKeyId", "v1"),
                required(location.secrets(), "workerGatewayTokenSecret"),
                production, objectMapper, clock
        ).issue(asset.storageKey(), asset.originalFilename(), disposition);
    }

    private ObjectStorageProvider provider(MediaAsset asset) {
        return storageProviders.require(asset.storageProvider());
    }

    private AccessGrant controlledContentUrl(MediaAsset asset, Disposition disposition) {
        String suffix = disposition == Disposition.ATTACHMENT ? "?disposition=attachment" : "";
        return new AccessGrant(
                "/api/content/media-assets/" + asset.id() + "/content" + suffix,
                clock.instant().plus(CONTROLLED_URL_LIFETIME)
        );
    }

    private static StorageObjectRef objectReference(MediaAsset asset) {
        return new StorageObjectRef(asset.storageKey(), asset.providerObjectId());
    }

    private static Duration ttl(Disposition disposition) {
        return disposition == Disposition.ATTACHMENT ? DOWNLOAD_TTL : PREVIEW_TTL;
    }

    private static boolean isLegacyRemote(MediaAsset asset) {
        return "LEGACY_REMOTE".equalsIgnoreCase(asset.storageProvider());
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private static String required(java.util.Map<String, String> values, String key) {
        String value = values.get(key);
        if (value == null || value.isBlank()) throw new IllegalStateException("Missing storage delivery setting: " + key);
        return value;
    }

    private static String value(java.util.Map<String, String> values, String key, String fallback) {
        String value = values.get(key);
        return value == null || value.isBlank() ? fallback : value;
    }
}
