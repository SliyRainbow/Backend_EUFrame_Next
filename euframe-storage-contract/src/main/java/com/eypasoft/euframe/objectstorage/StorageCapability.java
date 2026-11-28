package com.eypasoft.euframe.objectstorage;

/**
 * provider 能力项。上层通过能力协商选择行为分支（例如没有
 * {@link #LIST_PARTS} 的 provider 以数据库分片记录作为断点续传依据），
 * 而不是判断厂商名称。
 */
public enum StorageCapability {
    /** Bytes are on the application's own disk. Only these providers may use server streaming. */
    LOCAL_BYTES,
    /** Reads a strict bounded prefix with no full-object fallback or draining on close. */
    BOUNDED_PREFIX_READ,


    /** 支持为浏览器签发短期直传授权。 */
    BROWSER_DIRECT_UPLOAD,

    /** 支持列出 provider 侧已上传分片（断点续传的事实来源）。 */
    LIST_PARTS,

    /** 支持放弃上传并回收已上传分片。 */
    ABORT_UPLOAD,

    /** 支持查询对象元信息（HEAD）。 */
    HEAD_OBJECT,

    /** 读取时支持 HTTP Range（音视频拖动播放依赖此能力）。 */
    RANGE_READ,

    /** 支持签发短期读取地址（预签名 GET 或等效机制）。 */
    TEMPORARY_READ_URL,

    /** 支持删除对象。 */
    DELETE_OBJECT
}
