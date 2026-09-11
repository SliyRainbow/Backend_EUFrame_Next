package com.eypasoft.euframe.system.entity;

import com.eypasoft.euframe.common.utils.JsonMapConverter;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.Map;

@Entity
@Table(schema = "system", name = "storage_location")
public class StorageLocationEntity {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(name = "location_code", nullable = false, unique = true, length = 64) private String locationCode;
    @Column(name = "display_name", nullable = false, length = 128) private String displayName;
    @Column(name = "provider_kind", nullable = false, length = 32) private String providerKind;
    @Column(nullable = false) private boolean enabled;
    @Column(name = "default_upload", nullable = false) private boolean defaultUpload;
    @Column(name = "delivery_mode", nullable = false, length = 32) private String deliveryMode;
    @Column(name = "delivery_base_url", nullable = false, length = 512) private String deliveryBaseUrl;
    @Convert(converter = JsonMapConverter.class)
    @Column(name = "settings_json", nullable = false, columnDefinition = "TEXT") private Map<String, Object> settings;
    @Column(name = "encrypted_secrets", nullable = false, columnDefinition = "TEXT") private String encryptedSecrets;
    @Column(name = "updated_at", nullable = false) private Instant updatedAt;

    public Long getId() { return id; }
    public String getLocationCode() { return locationCode; } public void setLocationCode(String v) { locationCode = v; }
    public String getDisplayName() { return displayName; } public void setDisplayName(String v) { displayName = v; }
    public String getProviderKind() { return providerKind; } public void setProviderKind(String v) { providerKind = v; }
    public boolean isEnabled() { return enabled; } public void setEnabled(boolean v) { enabled = v; }
    public boolean isDefaultUpload() { return defaultUpload; } public void setDefaultUpload(boolean v) { defaultUpload = v; }
    public String getDeliveryMode() { return deliveryMode; } public void setDeliveryMode(String v) { deliveryMode = v; }
    public String getDeliveryBaseUrl() { return deliveryBaseUrl; } public void setDeliveryBaseUrl(String v) { deliveryBaseUrl = v; }
    public Map<String, Object> getSettings() { return settings; } public void setSettings(Map<String, Object> v) { settings = v; }
    public String getEncryptedSecrets() { return encryptedSecrets; } public void setEncryptedSecrets(String v) { encryptedSecrets = v; }
    public Instant getUpdatedAt() { return updatedAt; } public void setUpdatedAt(Instant v) { updatedAt = v; }
}
