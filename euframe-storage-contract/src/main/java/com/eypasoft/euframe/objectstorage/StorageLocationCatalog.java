package com.eypasoft.euframe.objectstorage;

import java.util.List;
import java.util.Optional;

/** Runtime read port for storage locations. Persistence and secret decryption live outside adapters. */
public interface StorageLocationCatalog {
    /** Resolve an enabled location for administrative/runtime availability checks. */
    Optional<StorageLocationDefinition> find(String locationCode);
    /** Resolve a location even when disabled, for historical assets and remote-upload cleanup. */
    Optional<StorageLocationDefinition> findAny(String locationCode);
    Optional<StorageLocationDefinition> defaultUploadLocation();
    List<StorageLocationDefinition> allEnabled();
    /** Codes only: includes disabled locations and does not decrypt/initialize other locations. */
    List<String> allLocationCodes();
}
