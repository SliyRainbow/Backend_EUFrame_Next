package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.objectstorage.StorageLocationCatalog;
import com.eypasoft.euframe.objectstorage.StorageLocationDefinition;
import com.eypasoft.euframe.system.entity.StorageLocationEntity;
import com.eypasoft.euframe.system.repository.StorageLocationRepository;
import org.springframework.context.annotation.DependsOn;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The runtime side of the storage locations: what uploads, delivery and recovery look up. Secrets are decrypted
 * here for the adapters only; the admin console never receives them (see {@link StorageLocationAdminService}).
 */
@Service
@DependsOn("storageCredentialRotation")
public class StorageLocationCatalogService implements StorageLocationCatalog {

    private final StorageLocationRepository repository;
    private final ConfigurationSecretCipher cipher;

    public StorageLocationCatalogService(StorageLocationRepository repository, ConfigurationSecretCipher cipher) {
        this.repository = repository;
        this.cipher = cipher;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<StorageLocationDefinition> find(String locationCode) {
        return repository.findByLocationCode(normalizeCode(locationCode))
                .filter(StorageLocationEntity::isEnabled)
                .map(this::definition);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<StorageLocationDefinition> findAny(String locationCode) {
        return repository.findByLocationCode(normalizeCode(locationCode)).map(this::definition);
    }

    @Override
    @Transactional
    public Optional<StorageLocationDefinition> defaultUploadLocation() {
        repository.lockConfiguration();
        return repository.findFirstByEnabledTrueAndDefaultUploadTrue().map(location -> {
            location.lockBinding(java.time.Instant.now());
            return definition(location);
        });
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
