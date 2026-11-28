package com.eypasoft.euframe.objectstorage;

/**
 * provider 支持的上传策略。上层根据策略决定分片字节的传输路径，
 * 但状态机（initiate → part → complete/abort）对三种策略完全一致。
 */
public enum UploadStrategy {

    /**
     * 浏览器直传：后端只签发短期分片授权（预签名 URL），
     * 文件字节由浏览器直接 PUT 到存储服务，不经过应用服务器。
     * 典型实现：Cloudflare R2、AWS S3、MinIO 等 S3 兼容服务。
     */
    DIRECT_MULTIPART,

    /**
     * 代理分片：浏览器把分片 PUT 给后端，由后端写入存储介质。
     * 典型实现：本地磁盘。仍然支持断点续传（已收分片记录在数据库）。
     */
    PROXY_MULTIPART,

    /**
     * 托管分片：浏览器把分片 PUT 给后端，后端按第三方平台自有协议
     * 上传（平台 Token 绝不下发浏览器）。适用于需要服务端调度的提供商协议；当前云存储上传策略要求客户端直传。
     */
    MANAGED_MULTIPART
}
