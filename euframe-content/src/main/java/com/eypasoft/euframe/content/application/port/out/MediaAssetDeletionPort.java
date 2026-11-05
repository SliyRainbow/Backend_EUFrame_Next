package com.eypasoft.euframe.content.application.port.out;

import java.util.List;

public interface MediaAssetDeletionPort {
    List<PendingDeletion> pending(int limit);
    void complete(long assetId);
    void retry(long assetId);

    record PendingDeletion(long assetId, String locationCode, String storageKey, String providerObjectId) { }
}
