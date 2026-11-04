package com.eypasoft.euframe.objectstorage;

import com.eypasoft.euframe.objectstorage.StorageAdapterDescriptor.ConfigurationField;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * How browsers receive the bytes of a storage location.
 *
 * <p>The set is closed: each mode is carried out by the media delivery of the content module, so a new mode is a
 * change there rather than an adapter plugin. Adapters declare which modes they can serve; the settings a mode
 * needs (the media gateway's audience and key) belong to the mode, whichever adapter stores the objects, and are
 * saved with the location's other settings. {@link #code()} is what the admin console sends and what
 * {@code system.storage_location.delivery_mode} stores.</p>
 */
public enum DeliveryMode {

    /** The site checks access and streams the bytes itself. */
    APPLICATION_STREAM("application-stream", List.of()),

    /** After the access check the browser is sent to a short-lived URL signed by the storage provider. */
    PROVIDER_PRESIGN("provider-presign", List.of()),

    /** After the access check the browser is sent to the media gateway with a link bound to its media session. */
    WORKER_GATEWAY("worker-gateway", WorkerGatewaySettings.FIELDS);

    private final String code;
    private final List<ConfigurationField> fields;

    DeliveryMode(String code, List<ConfigurationField> fields) {
        this.code = code;
        this.fields = fields;
    }

    public String code() {
        return code;
    }

    /** Settings this mode needs on the location besides the adapter's own. */
    public List<ConfigurationField> fields() {
        return fields;
    }

    /** The mode with this code, ignoring case and surrounding blanks. */
    public static Optional<DeliveryMode> fromCode(String code) {
        if (code == null) return Optional.empty();
        String normalized = code.trim().toLowerCase(Locale.ROOT);
        for (DeliveryMode mode : values()) {
            if (mode.code.equals(normalized)) return Optional.of(mode);
        }
        return Optional.empty();
    }
}
