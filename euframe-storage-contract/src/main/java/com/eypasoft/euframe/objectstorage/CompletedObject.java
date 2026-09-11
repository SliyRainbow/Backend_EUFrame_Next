package com.eypasoft.euframe.objectstorage;

/**
 * 完成上传后的对象引用与元信息。
 *
 * @param object   对象定位引用
 * @param byteSize provider 侧核实的对象总字节数
 * @param etag     对象级 ETag（可为 null）
 */
public record CompletedObject(StorageObjectRef object, long byteSize, String etag) {

    public CompletedObject {
        if (object == null) throw new IllegalArgumentException("object must not be null");
        if (byteSize <= 0) throw new IllegalArgumentException("byteSize must be positive");
        etag = etag == null || etag.isBlank() ? null : etag.trim();
    }
}
