package com.eypasoft.euframe.objectstorage;

/**
 * 对象的存储定位引用。storageKey 由服务端生成（不含用户可控文件名），
 * providerObjectId 是第三方平台自有的对象 ID（S3 类实现为 null）。
 */
public record StorageObjectRef(String storageKey, String providerObjectId) {

    public StorageObjectRef {
        if (storageKey == null || storageKey.isBlank()) {
            throw new IllegalArgumentException("storageKey must not be blank");
        }
        providerObjectId = providerObjectId == null || providerObjectId.isBlank()
                ? null : providerObjectId.trim();
    }

    public static StorageObjectRef ofKey(String storageKey) {
        return new StorageObjectRef(storageKey, null);
    }
}
