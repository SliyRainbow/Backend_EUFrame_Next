package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.domain.model.MediaAssetStatus;
import java.util.Optional;

public interface MediaAssetManagementPort {
    Optional<OwnedAsset> lockOwned(long ownerId, long assetId);
    boolean isInUse(long assetId);
    void rename(long assetId, String filename);
    /** Tombstone and enqueue object removal in the same database transaction. */
    void delete(long assetId);

    record OwnedAsset(String filename, MediaAssetStatus status) { }
}
