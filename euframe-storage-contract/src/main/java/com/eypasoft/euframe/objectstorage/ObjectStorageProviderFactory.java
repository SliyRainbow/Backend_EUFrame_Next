package com.eypasoft.euframe.objectstorage;

/**
 * Storage adapter plugin entry point. A new vendor contributes one Spring bean implementing this
 * interface (normally through Spring Boot auto-configuration); core website modules remain unchanged.
 */
public interface ObjectStorageProviderFactory {
    StorageAdapterDescriptor descriptor();
    ObjectStorageProvider create(StorageLocationDefinition location);
}
