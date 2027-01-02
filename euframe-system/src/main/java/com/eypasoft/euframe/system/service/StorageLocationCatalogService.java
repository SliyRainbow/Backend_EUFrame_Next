package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.objectstorage.StorageLocationCatalog;
import com.eypasoft.euframe.objectstorage.StorageLocationDefinition;
import com.eypasoft.euframe.system.entity.StorageLocationEntity;
import com.eypasoft.euframe.system.repository.StorageLocationRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.DependsOn;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The runtime side of the storage locations: what uploads, delivery and recovery look up. Secrets are decrypted
 * here for the adapters only; the admin console never receives them (see {@link StorageLocationAdminService}).
 */
@Service
@DependsOn("storageCredentialRotation")
public class StorageLocationCatalogService implements StorageLocationCatalog {

    static final Duration CACHE_TTL = Duration.ofSeconds(30);
    private static final int MAX_CACHE_ENTRIES = 256;

    private final StorageLocationRepository repository;
    private final ConfigurationSecretCipher cipher;
    private final Clock clock;
    private final ConcurrentHashMap<String, CachedDefinition> byCode = new ConcurrentHashMap<>();
    private final AtomicLong cacheEpoch = new AtomicLong();
    private volatile CachedDefault defaultUploadCache;

    @Autowired
    public StorageLocationCatalogService(StorageLocationRepository repository, ConfigurationSecretCipher cipher) {
        this(repository, cipher, Clock.systemUTC());
    }

    StorageLocationCatalogService(StorageLocationRepository repository, ConfigurationSecretCipher cipher, Clock clock) {
        this.repository = repository;
        this.cipher = cipher;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<StorageLocationDefinition> find(String locationCode) {
        return findAny(locationCode).filter(StorageLocationDefinition::enabled);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<StorageLocationDefinition> findAny(String locationCode) {
        String normalized = normalizeCode(locationCode);
        Instant now = clock.instant();
        CachedDefinition cached = byCode.get(normalized);
        if (cached != null && now.isBefore(cached.expiresAt())) {
            return Optional.of(cached.definition());
        }
        long epoch = cacheEpoch.get();
        return repository.findByLocationCode(normalized).map(entity -> {
            StorageLocationDefinition def = definition(entity);
            Instant expiresAt = now.plus(CACHE_TTL);
            boolean bindingLocked = entity.getBindingLockedAt() != null;
            publishCodeCache(normalized, def, bindingLocked, expiresAt, epoch);
            return def;
        });
    }

    @Override
    @Transactional
    public Optional<StorageLocationDefinition> defaultUploadLocation() {
        Instant now = clock.instant();
        CachedDefault cached = defaultUploadCache;
        if (cached != null && now.isBefore(cached.expiresAt())
                && cached.bindingLocked()
                && cached.definition().enabled()
                && cached.definition().defaultUpload()) {
            return Optional.of(cached.definition());
        }
        long epoch = cacheEpoch.get();
        repository.lockConfiguration();
        return repository.findFirstByEnabledTrueAndDefaultUploadTrue().map(location -> {
            location.lockBinding(now);
            StorageLocationDefinition def = definition(location);
            boolean bindingLocked = location.getBindingLockedAt() != null;
            Instant expiresAt = now.plus(CACHE_TTL);
            publishDefaultCache(def, bindingLocked, expiresAt, epoch);
            return def;
        });
    }

    @Override
    public void evictAll() {
        cacheEpoch.incrementAndGet();
        byCode.clear();
        defaultUploadCache = null;
    }

    private void publishCodeCache(String normalized, StorageLocationDefinition def, boolean bindingLocked,
                                  Instant expiresAt, long epoch) {
        Runnable update = () -> {
            if (cacheEpoch.get() != epoch) return;
            putBounded(normalized, new CachedDefinition(def, expiresAt));
            if (bindingLocked && def.enabled() && def.defaultUpload()) {
                defaultUploadCache = new CachedDefault(def, true, expiresAt);
            }
        };
        runAfterCommitOrNow(update);
    }

    private void publishDefaultCache(StorageLocationDefinition def, boolean bindingLocked,
                                     Instant expiresAt, long epoch) {
        Runnable update = () -> {
            if (cacheEpoch.get() != epoch) return;
            String normalized = normalizeCode(def.locationCode());
            putBounded(normalized, new CachedDefinition(def, expiresAt));
            defaultUploadCache = new CachedDefault(def, bindingLocked, expiresAt);
        };
        runAfterCommitOrNow(update);
    }

    private void putBounded(String normalized, CachedDefinition entry) {
        if (byCode.size() >= MAX_CACHE_ENTRIES && !byCode.containsKey(normalized)) {
            Instant now = clock.instant();
            byCode.entrySet().removeIf(existing -> !now.isBefore(existing.getValue().expiresAt()));
            if (byCode.size() >= MAX_CACHE_ENTRIES) {
                byCode.clear();
            }
        }
        byCode.put(normalized, entry);
    }

    private static void runAfterCommitOrNow(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    private record CachedDefinition(StorageLocationDefinition definition, Instant expiresAt) {
    }

    private record CachedDefault(StorageLocationDefinition definition, boolean bindingLocked, Instant expiresAt) {
    }

    @Override
    @Transactional(readOnly = true)
    public List<StorageLocationDefinition> allEnabled() {
        return repository.findAllByEnabledTrueOrderByDisplayNameAsc().stream().map(this::definition).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<StorageLocationDefinition> allEnabledWithoutSecrets() {
        return repository.findAllByEnabledTrueOrderByDisplayNameAsc().stream()
                .map(this::definitionWithoutSecrets)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> allLocationCodes() {
        return repository.findAllLocationCodes();
    }

    private StorageLocationDefinition definition(StorageLocationEntity entity) {
        return new StorageLocationDefinition(entity.getLocationCode(), entity.getDisplayName(), entity.getProviderKind(),
                entity.isEnabled(), entity.isDefaultUpload(), entity.getDeliveryMode(), entity.getDeliveryBaseUrl(),
                entity.settingValues(), cipher.decrypt(entity.getLocationCode(), entity.getEncryptedSecrets()),
                entity.getUpdatedAt());
    }

    private StorageLocationDefinition definitionWithoutSecrets(StorageLocationEntity entity) {
        return new StorageLocationDefinition(entity.getLocationCode(), entity.getDisplayName(), entity.getProviderKind(),
                entity.isEnabled(), entity.isDefaultUpload(), entity.getDeliveryMode(), entity.getDeliveryBaseUrl(),
                entity.settingValues(), java.util.Map.of(),
                entity.getUpdatedAt());
    }

    static String normalizeCode(String locationCode) {
        return locationCode == null ? "" : locationCode.trim().toLowerCase(Locale.ROOT);
    }
}
