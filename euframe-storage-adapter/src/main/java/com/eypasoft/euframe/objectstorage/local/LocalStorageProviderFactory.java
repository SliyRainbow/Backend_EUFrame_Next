package com.eypasoft.euframe.objectstorage.local;

import com.eypasoft.euframe.objectstorage.DeliveryMode;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderFactory;
import com.eypasoft.euframe.objectstorage.StorageAdapterDescriptor;
import com.eypasoft.euframe.objectstorage.StorageAdapterDescriptor.ConfigurationField;
import com.eypasoft.euframe.objectstorage.StorageAdapterDescriptor.FieldType;
import com.eypasoft.euframe.objectstorage.StorageLocationDefinition;

import java.nio.file.Path;
import java.util.List;

/** Built-in plugin for a private directory on the backend's own disk: development and single-host sites. */
public final class LocalStorageProviderFactory implements ObjectStorageProviderFactory {

    private static final String DEFAULT_ROOT = "./uploads/content-private";

    @Override
    public StorageAdapterDescriptor descriptor() {
        return new StorageAdapterDescriptor("local", "本地私有磁盘", "适用于开发环境或单机部署。",
                List.of(new ConfigurationField("root", "存储目录", FieldType.PATH, true, false, true, DEFAULT_ROOT,
                        "必须是服务端可写目录")),
                List.of(DeliveryMode.APPLICATION_STREAM));
    }

    @Override
    public ObjectStorageProvider create(StorageLocationDefinition location) {
        String root = location.settings().getOrDefault("root", DEFAULT_ROOT);
        return new LocalDiskStorageProvider(location.locationCode(), Path.of(root));
    }
}
