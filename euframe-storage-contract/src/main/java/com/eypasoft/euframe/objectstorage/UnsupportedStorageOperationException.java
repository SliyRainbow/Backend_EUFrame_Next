package com.eypasoft.euframe.objectstorage;

/**
 * provider 不支持所请求的操作（能力协商失败时抛出）。
 * 正常流程中上层应先检查 {@link ProviderDescriptor#supports}，
 * 本异常出现意味着编排逻辑存在缺陷。
 */
public class UnsupportedStorageOperationException extends ObjectStorageException {

    public UnsupportedStorageOperationException(String locationCode, String operation) {
        super(ErrorKind.CONFIGURATION,
                "storage location '" + locationCode + "' does not support operation: " + operation);
    }
}
