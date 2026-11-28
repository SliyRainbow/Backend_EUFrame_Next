package com.eypasoft.euframe.objectstorage;

import java.util.List;

/**
 * Self-describing admin schema supplied by a storage adapter plugin.
 *
 * @param deliveryModes how this adapter's objects can reach browsers; settings a mode needs come with the mode
 * @param readOnly      the backend can only deliver existing objects of such a location; it cannot be the
 *                      default upload location
 */
public record StorageAdapterDescriptor(
        String providerKind,
        String displayName,
        String description,
        List<ConfigurationField> fields,
        List<DeliveryMode> deliveryModes,
        boolean readOnly,
        boolean serverUploadTransit
) {
    public StorageAdapterDescriptor {
        fields = fields == null ? List.of() : List.copyOf(fields);
        deliveryModes = deliveryModes == null ? List.of() : List.copyOf(deliveryModes);
        if (deliveryModes.isEmpty()) throw new IllegalArgumentException("an adapter must serve at least one delivery mode");
    }

    public StorageAdapterDescriptor(String providerKind, String displayName, String description,
                                    List<ConfigurationField> fields, List<DeliveryMode> deliveryModes, boolean readOnly) {
        this(providerKind, displayName, description, fields, deliveryModes, readOnly, false);
    }

    public StorageAdapterDescriptor(String providerKind, String displayName, String description,
                                    List<ConfigurationField> fields, List<DeliveryMode> deliveryModes) {
        this(providerKind, displayName, description, fields, deliveryModes, false);
    }

    /**
     * @param locationBinding part of where the location's objects live (endpoint, bucket, root directory): it
     *                        cannot change once assets or upload sessions use the location
     */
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
