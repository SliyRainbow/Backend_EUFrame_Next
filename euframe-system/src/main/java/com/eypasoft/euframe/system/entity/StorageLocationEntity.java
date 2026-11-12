package com.eypasoft.euframe.system.entity;

import com.eypasoft.euframe.common.utils.JsonMapConverter;
import com.eypasoft.euframe.objectstorage.DeliveryMode;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A configured storage location. {@code settings} holds the adapter's and the delivery mode's plain settings;
 * their secrets are sealed together in {@code encryptedSecrets} (see ConfigurationSecretCipher).
 */
@Entity
@Table(schema = "system", name = "storage_location")
public class StorageLocationEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "location_code", nullable = false, unique = true, length = 64)
    private String locationCode;

    @Column(name = "display_name", nullable = false, length = 128)
    private String displayName;

    @Column(name = "provider_kind", nullable = false, length = 32)
    private String providerKind;

    @Column(nullable = false)
    private boolean enabled;

    @Column(name = "default_upload", nullable = false)
    private boolean defaultUpload;

    @Convert(converter = DeliveryModeConverter.class)
    @Column(name = "delivery_mode", nullable = false, length = 32)
    private DeliveryMode deliveryMode;

    @Column(name = "delivery_base_url", nullable = false, length = 512)
    private String deliveryBaseUrl;

    @Convert(converter = JsonMapConverter.class)
    @Column(name = "settings_json", nullable = false, columnDefinition = "TEXT")
    private Map<String, Object> settings;

    @Column(name = "encrypted_secrets", nullable = false, columnDefinition = "TEXT")
    private String encryptedSecrets;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** First upload selection; binding protection survives failed or later-deleted uploads. */
    @Column(name = "binding_locked_at")
    private Instant bindingLockedAt;

    public Instant getBindingLockedAt() { return bindingLockedAt; }

    public void lockBinding(Instant at) {
        if (bindingLockedAt == null) bindingLockedAt = at;
    }

    /** The settings as text, the way adapters and delivery read them. */
    public Map<String, String> settingValues() {
        Map<String, String> values = new LinkedHashMap<>();
        if (settings != null) settings.forEach((key, value) -> values.put(key, value == null ? "" : String.valueOf(value)));
        return Map.copyOf(values);
    }

    public Long getId() {
        return id;
    }

    public String getLocationCode() {
        return locationCode;
    }

    public void setLocationCode(String locationCode) {
        this.locationCode = locationCode;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public String getProviderKind() {
        return providerKind;
    }

    public void setProviderKind(String providerKind) {
        this.providerKind = providerKind;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isDefaultUpload() {
        return defaultUpload;
    }

    public void setDefaultUpload(boolean defaultUpload) {
        this.defaultUpload = defaultUpload;
    }

    public DeliveryMode getDeliveryMode() {
        return deliveryMode;
    }

    public void setDeliveryMode(DeliveryMode deliveryMode) {
        this.deliveryMode = deliveryMode;
    }

    public String getDeliveryBaseUrl() {
        return deliveryBaseUrl;
    }

    public void setDeliveryBaseUrl(String deliveryBaseUrl) {
        this.deliveryBaseUrl = deliveryBaseUrl;
    }

    public Map<String, Object> getSettings() {
        return settings;
    }

    public void setSettings(Map<String, Object> settings) {
        this.settings = settings;
    }

    public String getEncryptedSecrets() {
        return encryptedSecrets;
    }

    public void setEncryptedSecrets(String encryptedSecrets) {
        this.encryptedSecrets = encryptedSecrets;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
