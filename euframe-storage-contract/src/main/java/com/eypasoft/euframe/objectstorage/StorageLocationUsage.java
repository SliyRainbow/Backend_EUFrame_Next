package com.eypasoft.euframe.objectstorage;

/**
 * Vendor-neutral query used to protect the identity of locations already referenced by business data.
 * Feature modules contribute implementations without coupling the system module to their tables.
 */
public interface StorageLocationUsage {
    boolean isReferenced(String locationCode);
}
