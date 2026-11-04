package com.eypasoft.euframe.objectstorage;

import java.net.URI;
import java.util.Set;

/**
 * Storage adapter plugin entry point. A new vendor contributes one Spring bean implementing this
 * interface (normally through Spring Boot auto-configuration); core website modules remain unchanged.
 */
public interface ObjectStorageProviderFactory {
    StorageAdapterDescriptor descriptor();
    ObjectStorageProvider create(StorageLocationDefinition location);

    /**
     * Where the browser connects to this location directly: presigned part uploads, and presigned reads when the
     * location is delivered with {@code provider-presign}. The site allows their origins in its content security
     * policy (connect-src), so a location changed in the admin needs no frontend rebuild. Gateway and same-site
     * delivery addresses come from the location's delivery settings, not from the adapter. Adapters whose bytes
     * never leave the server, or whose browser addresses are handed out per request, keep the default.
     */
    default Set<URI> browserEndpoints(StorageLocationDefinition location) {
        return Set.of();
    }
}
