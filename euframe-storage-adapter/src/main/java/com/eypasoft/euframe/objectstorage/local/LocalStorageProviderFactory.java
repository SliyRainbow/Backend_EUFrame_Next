package com.eypasoft.euframe.objectstorage.local;

import com.eypasoft.euframe.objectstorage.*;
import java.nio.file.Path;
import java.util.List;

public final class LocalStorageProviderFactory implements ObjectStorageProviderFactory {
    @Override public StorageAdapterDescriptor descriptor() {
        return new StorageAdapterDescriptor("local", "本地私有磁盘", "适用于开发环境或单机部署。",
                List.of(new StorageAdapterDescriptor.ConfigurationField("root", "存储目录",
                        StorageAdapterDescriptor.FieldType.PATH, true, false, true, "./uploads/content-private", "必须是服务端可写目录")),
                List.of("application-stream"));
    }
    @Override public ObjectStorageProvider create(StorageLocationDefinition location) {
        String root = location.settings().getOrDefault("root", "./uploads/content-private");
        return new LocalDiskStorageProvider(location.locationCode(), Path.of(root));
    }
}
