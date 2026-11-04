package com.eypasoft.euframe.objectstorage;

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * The installed storage adapters, by provider kind. Kinds compare without case or surrounding blanks; two
 * adapters claiming one kind are refused, so the mistake shows at startup instead of picking one at random.
 */
public final class StorageAdapterRegistry {

    private final Map<String, ObjectStorageProviderFactory> adapters;

    public StorageAdapterRegistry(List<ObjectStorageProviderFactory> factories) {
        Map<String, ObjectStorageProviderFactory> byKind = new TreeMap<>();
        for (ObjectStorageProviderFactory factory : factories) {
            String kind = normalize(factory.descriptor().providerKind());
            if (byKind.put(kind, factory) != null) {
                throw new IllegalStateException("Duplicate storage adapter: " + kind);
            }
        }
        this.adapters = Collections.unmodifiableMap(byKind);
    }

    public Optional<ObjectStorageProviderFactory> find(String providerKind) {
        return Optional.ofNullable(adapters.get(normalize(providerKind)));
    }

    /** Descriptors of every installed adapter, ordered by provider kind. */
    public List<StorageAdapterDescriptor> descriptors() {
        return adapters.values().stream().map(ObjectStorageProviderFactory::descriptor).toList();
    }

    private static String normalize(String providerKind) {
        return providerKind == null ? "" : providerKind.trim().toLowerCase(Locale.ROOT);
    }
}
