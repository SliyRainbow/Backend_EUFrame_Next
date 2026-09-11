package com.eypasoft.euframe.objectstorage;

import java.util.List;

/** Self-describing admin schema supplied by a storage adapter plugin. */
public record StorageAdapterDescriptor(
        String providerKind,
        String displayName,
        String description,
        List<ConfigurationField> fields,
        List<String> deliveryModes
) {
    public StorageAdapterDescriptor {
        fields = fields == null ? List.of() : List.copyOf(fields);
        deliveryModes = deliveryModes == null ? List.of() : List.copyOf(deliveryModes);
    }

    public record ConfigurationField(
            String key,
            String label,
            FieldType type,
            boolean required,
            boolean secret,
            boolean locationBinding,
            String defaultValue,
            String help
    ) { }

    public enum FieldType { TEXT, URL, NUMBER, BOOLEAN, PASSWORD, PATH }
}
