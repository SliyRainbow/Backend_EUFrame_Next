package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.api.model.MediaAssetStatus;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

public interface MediaAssetManagementPort {
    Optional<OwnedAsset> lockOwned(long ownerId, long assetId);
    Map<Long, OwnedAsset> lockOwnedBatch(long ownerId, Collection<Long> assetIds);
    boolean isInUse(long assetId);
    Set<Long> findInUseBatch(Collection<Long> assetIds);
    void rename(long assetId, String filename);
    /** Tombstone and enqueue object removal in the same database transaction. */
    void delete(long assetId);
    /** Tombstone and enqueue object removal for a batch of assets in the same database transaction. */
    void deleteBatch(Collection<Long> assetIds);

    record OwnedAsset(String filename, MediaAssetStatus status) { }
}
