package com.eypasoft.euframe.objectstorage.local;

import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderContract;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

class LocalDiskStorageProviderContractTest extends ObjectStorageProviderContract {

    @TempDir
    Path root;

    private LocalDiskStorageProvider provider;

    @BeforeEach
    void setUp() {
        provider = new LocalDiskStorageProvider("local-contract", root);
    }

    @Override
    protected ObjectStorageProvider provider() {
        return provider;
    }
}
