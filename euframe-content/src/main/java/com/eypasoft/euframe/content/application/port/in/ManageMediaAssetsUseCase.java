package com.eypasoft.euframe.content.application.port.in;

import java.util.List;

public interface ManageMediaAssetsUseCase {
    int MAX_BATCH_SIZE = 50;

    void rename(long ownerId, long assetId, String filename);
    void delete(long ownerId, long assetId);
    BatchDeleteResult batchDelete(long ownerId, List<Long> assetIds);

    record FailedAsset(String id, int status, String reason) { }

    record BatchDeleteResult(List<String> succeeded, List<FailedAsset> failed) {
        public BatchDeleteResult {
            succeeded = List.copyOf(succeeded);
            failed = List.copyOf(failed);
        }
    }
}
