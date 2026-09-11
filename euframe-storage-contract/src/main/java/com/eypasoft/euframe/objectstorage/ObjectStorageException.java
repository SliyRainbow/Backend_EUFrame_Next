package com.eypasoft.euframe.objectstorage;

/**
 * 对象存储操作失败的统一异常。message 面向日志与内部诊断，
 * 不得包含签名 URL、凭据或 provider 内部错误的敏感细节;
 * 面向用户的提示由上层业务翻译。
 */
public class ObjectStorageException extends RuntimeException {

    private final ErrorKind kind;

    public ObjectStorageException(ErrorKind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public ObjectStorageException(ErrorKind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public ErrorKind kind() {
        return kind;
    }

    /** 供上层做行为决策（重试/失败/幂等成功）的稳定错误类别。 */
    public enum ErrorKind {
        /** 上传上下文在 provider 侧已不存在（可能已完成或已被回收）。 */
        UPLOAD_NOT_FOUND,
        /** 对象不存在。 */
        OBJECT_NOT_FOUND,
        /** 分片不完整或大小与布局不符，不能完成上传。 */
        PARTS_INCONSISTENT,
        /** provider 暂时不可用，可重试。 */
        TRANSIENT,
        /** 配置错误（凭据、endpoint、桶等），重试无意义。 */
        CONFIGURATION,
        /** 其他不可归类失败。 */
        INTERNAL
    }
}
