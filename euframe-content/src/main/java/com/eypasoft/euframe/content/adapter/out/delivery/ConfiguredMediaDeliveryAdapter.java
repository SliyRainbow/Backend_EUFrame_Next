package com.eypasoft.euframe.content.adapter.out.delivery;

import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.utils.SharedCookieDomain;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.objectstorage.DeliveryMode;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderRegistry;
import com.eypasoft.euframe.objectstorage.ReadGrant;
import com.eypasoft.euframe.objectstorage.ReadGrantCommand;
import com.eypasoft.euframe.objectstorage.StorageCapability;
import com.eypasoft.euframe.objectstorage.StorageObjectRef;
import com.eypasoft.euframe.objectstorage.StorageLocationCatalog;
import com.eypasoft.euframe.objectstorage.StorageLocationDefinition;
import com.eypasoft.euframe.objectstorage.WorkerGatewaySettings;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

@Component
public class ConfiguredMediaDeliveryAdapter implements MediaDeliveryPort {

    private static final Duration PROVIDER_PREVIEW_TTL = Duration.ofHours(1);
    private static final Duration PROVIDER_DOWNLOAD_TTL = Duration.ofMinutes(10);
    private static final Duration CONTROLLED_URL_LIFETIME = Duration.ofHours(1);
    /**
     * Gateway link lifetimes. Rounding keeps the URL, and so the browser's copy, stable within each step:
     * every new step costs the browser one more gateway request per file it shows again.
     * <ul>
     *   <li>Public assets: 6–7 hours, with a new URL every hour to reuse browser caches.</li>
     *   <li>Restricted assets, including audio and video: 20–30 minutes, bounding the validity of
     *   previously issued grants after access is revoked.</li>
     * </ul>
     * The Worker caps inline links at 8 hours and the browser's copy at 1 hour.
     */
    private static final Duration GATEWAY_LONG_MINIMUM = Duration.ofHours(6);
    private static final Duration GATEWAY_LONG_STEP = Duration.ofHours(1);
    private static final Duration GATEWAY_SHORT_MINIMUM = Duration.ofMinutes(20);
    private static final Duration GATEWAY_SHORT_STEP = Duration.ofMinutes(10);
    private static final Duration GATEWAY_OPEN_INLINE_MINIMUM = Duration.ofMinutes(15);
    private static final Duration GATEWAY_OPEN_INLINE_STEP = Duration.ofMinutes(5);
    private static final Duration GATEWAY_DOWNLOAD_LIFETIME = Duration.ofMinutes(30);
    private static final Duration GATEWAY_OPEN_DOWNLOAD_LIFETIME = Duration.ofMinutes(20);
    /**
     * Every browser without a session asks for the cookie domain (each cookieless render does), and working
     * it out reads the storage locations: reuse the answer for a minute. Admin changes apply within it.
     */
    private static final Duration COOKIE_DOMAIN_REUSE = Duration.ofMinutes(1);

    private final ObjectStorageProviderRegistry storageProviders;
    private final StorageLocationCatalog locations;
    private final Supplier<String> siteUrl;
    private final boolean production;
    private final Clock clock;
    private volatile CookieDomain cookieDomain;

    @Autowired
    public ConfiguredMediaDeliveryAdapter(
            ObjectStorageProviderRegistry storageProviders,
            StorageLocationCatalog locations,
            RuntimeSettingsProvider settings,
            Environment environment
    ) {
        this(storageProviders, locations, settings::siteUrl,
                Arrays.stream(environment.getActiveProfiles())
                        .anyMatch(profile -> "prod".equals(profile) || "preview".equals(profile)),
                Clock.systemUTC());
    }

    ConfiguredMediaDeliveryAdapter(
            ObjectStorageProviderRegistry storageProviders,
            StorageLocationCatalog locations,
            boolean production,
            Clock clock
    ) {
        this(storageProviders, locations, () -> "", production, clock);
    }

    ConfiguredMediaDeliveryAdapter(
            ObjectStorageProviderRegistry storageProviders,
            StorageLocationCatalog locations,
            Supplier<String> siteUrl,
            boolean production,
            Clock clock
    ) {
        this.storageProviders = storageProviders;
        this.locations = locations;
        this.siteUrl = siteUrl;
        this.production = production;
        this.clock = clock;
    }

    @Override
    public AccessGrant preview(MediaAsset asset) {
        if (asset.isExternalLink()) return new AccessGrant(asset.storageKey(), clock.instant().plus(PROVIDER_PREVIEW_TTL));
        return controlledContentUrl(asset, Disposition.INLINE);
    }

    @Override
    public boolean deliversThroughGateway(MediaAsset asset) {
        return !asset.isExternalLink() && location(asset).deliveryMode() == DeliveryMode.WORKER_GATEWAY;
    }

    @Override
    public AccessGrant gatewayLink(MediaAsset asset, Disposition disposition, BrowserSession session, Exposure exposure) {
        WorkerGatewaySigner signer = gatewaySigner(asset);
        if (disposition == Disposition.ATTACHMENT) {
            return signer.attachment(asset.storageKey(), asset.originalFilename(), session, GATEWAY_DOWNLOAD_LIFETIME);
        }
        return exposure == Exposure.PUBLIC
                ? signer.inline(asset.storageKey(), session, GATEWAY_LONG_MINIMUM, GATEWAY_LONG_STEP)
                : signer.inline(asset.storageKey(), session, GATEWAY_SHORT_MINIMUM, GATEWAY_SHORT_STEP);
    }

    @Override
    public AccessGrant openGatewayLink(MediaAsset asset, Disposition disposition) {
        WorkerGatewaySigner signer = gatewaySigner(asset);
        if (disposition == Disposition.ATTACHMENT) {
            return signer.openAttachment(asset.storageKey(), asset.originalFilename(), GATEWAY_OPEN_DOWNLOAD_LIFETIME);
        }
        return signer.openInline(asset.storageKey(), GATEWAY_OPEN_INLINE_MINIMUM, GATEWAY_OPEN_INLINE_STEP);
    }

    private WorkerGatewaySigner gatewaySigner(MediaAsset asset) {
        StorageLocationDefinition location = location(asset);
        if (asset.isExternalLink() || location.deliveryMode() != DeliveryMode.WORKER_GATEWAY) {
            throw new IllegalStateException("Asset is not delivered through the media gateway: " + asset.id());
        }
        // The Worker reads its bucket binding by key; provider-assigned object IDs have no key there.
        if (asset.providerObjectId() != null) {
            throw new IllegalStateException("Worker gateway delivery requires key-addressed objects");
        }
        return new WorkerGatewaySigner(
                location.deliveryBaseUrl(), required(location.settings(), WorkerGatewaySettings.AUDIENCE),
                value(location.settings(), WorkerGatewaySettings.KEY_ID, WorkerGatewaySettings.DEFAULT_KEY_ID),
                required(location.secrets(), WorkerGatewaySettings.TOKEN_SECRET),
                production, clock);
    }

    @Override
    public Optional<String> sessionCookieDomain() {
        Instant now = clock.instant();
        CookieDomain known = cookieDomain;
        if (known != null && now.isBefore(known.reuseUntil())) return known.domain();
        Optional<String> domain = deriveSessionCookieDomain();
        cookieDomain = new CookieDomain(domain, now.plus(COOKIE_DOMAIN_REUSE));
        return domain;
    }

    /**
     * Gateways the browser reaches on their own host need the cookie on the parent domain they share with
     * the site. With several gateways, the
     * broadest shared domain covers them all. A gateway on another site can never get the cookie: the admin
     * console refuses such an address.
     */
    private Optional<String> deriveSessionCookieDomain() {
        Optional<String> siteHost = SharedCookieDomain.hostOf(siteUrl.get());
        if (siteHost.isEmpty()) return Optional.empty();
        return locations.allEnabled().stream()
                .filter(location -> location.deliveryMode() == DeliveryMode.WORKER_GATEWAY)
                .map(location -> SharedCookieDomain.hostOf(location.deliveryBaseUrl()))
                .flatMap(Optional::stream)
                .map(gatewayHost -> SharedCookieDomain.of(siteHost.get(), gatewayHost))
                .flatMap(Optional::stream)
                .min(Comparator.comparingInt(String::length));
    }

    private record CookieDomain(Optional<String> domain, Instant reuseUntil) {
    }

    @Override
    public Optional<AccessGrant> directRead(MediaAsset asset, Disposition disposition) {
        if (asset.isExternalLink()) return Optional.of(externalGrant(asset));
        if (deliversThroughGateway(asset)) return Optional.empty();
        ObjectStorageProvider provider = storageProviders.require(asset.storageLocationCode());
        if (provider.describe().supports(StorageCapability.LOCAL_BYTES)) return Optional.empty();
        return Optional.of(providerReadGrant(asset, disposition));
    }

    private AccessGrant externalGrant(MediaAsset asset) {
        java.net.URI uri = java.net.URI.create(asset.storageKey());
        if (!("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                || uri.getHost() == null || uri.getUserInfo() != null) {
            throw new IllegalStateException("Invalid external media address");
        }
        return new AccessGrant(uri.toASCIIString(), clock.instant().plus(PROVIDER_DOWNLOAD_TTL));
    }

    private StorageLocationDefinition location(MediaAsset asset) {
        return locations.findAny(asset.storageLocationCode()).orElseThrow(() ->
                new IllegalStateException("Storage location is unavailable: " + asset.storageLocationCode()));
    }

    private AccessGrant providerReadGrant(MediaAsset asset, Disposition disposition) {
        ObjectStorageProvider provider = storageProviders.require(asset.storageLocationCode());
        if (!provider.describe().supports(StorageCapability.TEMPORARY_READ_URL)) {
            throw new IllegalStateException("Storage provider does not support temporary media access: "
                    + provider.describe().locationCode());
        }
        ReadGrant grant = provider.createReadGrant(new ReadGrantCommand(
                new StorageObjectRef(asset.storageKey(), asset.providerObjectId()),
                disposition == Disposition.ATTACHMENT
                        ? ReadGrantCommand.Disposition.ATTACHMENT : ReadGrantCommand.Disposition.INLINE,
                asset.originalFilename(),
                PROVIDER_DOWNLOAD_TTL
        ));
        java.net.URI uri = java.net.URI.create(grant.url());
        if (uri.getHost() == null || uri.getUserInfo() != null || uri.getFragment() != null
                || !(uri.getScheme().equalsIgnoreCase("https") || !production && uri.getScheme().equalsIgnoreCase("http"))) {
            throw new IllegalStateException("Storage adapter returned an invalid read URL");
        }
        if (!grant.expiresAt().isAfter(clock.instant()) || grant.expiresAt().isAfter(clock.instant().plus(PROVIDER_DOWNLOAD_TTL).plusSeconds(10))) {
            throw new IllegalStateException("Storage adapter violated the requested read-grant lifetime");
        }
        return new AccessGrant(grant.url(), grant.expiresAt());
    }

    private AccessGrant controlledContentUrl(MediaAsset asset, Disposition disposition) {
        String suffix = disposition == Disposition.ATTACHMENT ? "?disposition=attachment" : "";
        return new AccessGrant(
                "/api/v1/media/" + asset.id() + "/content" + suffix,
                clock.instant().plus(CONTROLLED_URL_LIFETIME)
        );
    }

    private static String required(Map<String, String> values, String key) {
        String value = values.get(key);
        if (value == null || value.isBlank()) throw new IllegalStateException("Missing storage delivery setting: " + key);
        return value;
    }

    private static String value(Map<String, String> values, String key, String fallback) {
        String value = values.get(key);
        return value == null || value.isBlank() ? fallback : value;
    }
}
