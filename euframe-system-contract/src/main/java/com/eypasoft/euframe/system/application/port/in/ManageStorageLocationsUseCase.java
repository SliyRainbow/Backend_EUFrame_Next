package com.eypasoft.euframe.system.application.port.in;

import com.eypasoft.euframe.objectstorage.DeliveryMode;
import com.eypasoft.euframe.objectstorage.StorageAdapterDescriptor;
import com.eypasoft.euframe.objectstorage.StorageAdapterDescriptor.ConfigurationField;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 对象存储适配器目录与存储位置管理入站契约。
 */
public interface ManageStorageLocationsUseCase {

    List<AdapterView> adapters();

    List<DeliveryModeView> deliveryModes();

    List<LocationView> listViews();

    LocationView save(SaveLocation command);

    void testConnection(String code);

    record AdapterView(
            String providerKind,
            String displayName,
            String description,
            List<ConfigurationField> fields,
            List<String> deliveryModes,
            boolean readOnly,
            boolean serverUploadTransit
    ) {
        public static AdapterView of(StorageAdapterDescriptor descriptor) {
            return new AdapterView(
                    descriptor.providerKind(),
                    descriptor.displayName(),
                    descriptor.description(),
                    descriptor.fields(),
                    descriptor.deliveryModes().stream().map(DeliveryMode::code).toList(),
                    descriptor.readOnly(),
                    descriptor.serverUploadTransit()
            );
        }
    }

    record DeliveryModeView(String code, List<ConfigurationField> fields) {
        public static DeliveryModeView of(DeliveryMode mode) {
            return new DeliveryModeView(mode.code(), mode.fields());
        }
    }

    record LocationView(
            String locationCode,
            String displayName,
            String providerKind,
            boolean enabled,
            boolean defaultUpload,
            String deliveryMode,
            String deliveryBaseUrl,
            Map<String, String> settings,
            Set<String> configuredSecretKeys,
            boolean referenced,
            Instant updatedAt
    ) { }

    record SaveLocation(
            String locationCode,
            String displayName,
            String providerKind,
            boolean enabled,
            boolean defaultUpload,
            String deliveryMode,
            String deliveryBaseUrl,
            Map<String, String> settings,
            Map<String, String> secrets
    ) { }
}
