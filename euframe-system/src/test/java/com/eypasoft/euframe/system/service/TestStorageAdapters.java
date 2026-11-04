package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.objectstorage.DeliveryMode;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderFactory;
import com.eypasoft.euframe.objectstorage.StorageAdapterDescriptor;
import com.eypasoft.euframe.objectstorage.StorageAdapterDescriptor.ConfigurationField;
import com.eypasoft.euframe.objectstorage.StorageAdapterDescriptor.FieldType;
import com.eypasoft.euframe.objectstorage.StorageAdapterRegistry;
import com.eypasoft.euframe.objectstorage.StorageLocationDefinition;

import java.net.URI;
import java.util.List;
import java.util.Set;

/** Stand-ins for the built-in adapters, so these tests do not depend on the adapter module. */
final class TestStorageAdapters {

    private TestStorageAdapters() {
    }

    static StorageAdapterRegistry registry() {
        return new StorageAdapterRegistry(List.of(new GatewayOnly(), new DirectUploads()));
    }

    /** A third-party read-only adapter, independent of the built-in S3/R2 support. */
    static final class GatewayOnly implements ObjectStorageProviderFactory {
        @Override
        public StorageAdapterDescriptor descriptor() {
            return new StorageAdapterDescriptor("gateway-only", "Gateway only", "test",
                    List.of(new ConfigurationField("bucket", "Bucket", FieldType.TEXT, true, false, true, "", "")),
                    List.of(DeliveryMode.WORKER_GATEWAY), true);
        }

        @Override
        public ObjectStorageProvider create(StorageLocationDefinition location) {
            throw new UnsupportedOperationException("not used");
        }
    }

    /** Like the S3 adapter: browsers upload parts to, and read presigned objects from, the endpoint. */
    static final class DirectUploads implements ObjectStorageProviderFactory {
        @Override
        public StorageAdapterDescriptor descriptor() {
            return new StorageAdapterDescriptor("direct", "Direct uploads", "test",
                    List.of(new ConfigurationField("endpoint", "Endpoint", FieldType.URL, true, false, true, "", ""),
                            new ConfigurationField("accessKey", "Access key", FieldType.PASSWORD, true, true, false, "", "")),
                    List.of(DeliveryMode.PROVIDER_PRESIGN, DeliveryMode.WORKER_GATEWAY));
        }

        @Override
        public ObjectStorageProvider create(StorageLocationDefinition location) {
            throw new UnsupportedOperationException("not used");
        }

        @Override
        public Set<URI> browserEndpoints(StorageLocationDefinition location) {
            String endpoint = location.settings().get("endpoint");
            if (endpoint == null) throw new IllegalArgumentException("missing endpoint");
            return Set.of(URI.create(endpoint));
        }
    }
}
