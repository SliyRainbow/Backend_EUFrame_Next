package com.eypasoft.euframe.content.api.model;

/**
 * 媒体资产存储与审核生命周期状态。
 */
public enum MediaAssetStatus {
    UPLOADING,
    PROCESSING,
    READY,
    FAILED,
    QUARANTINED,
    DELETED
}
