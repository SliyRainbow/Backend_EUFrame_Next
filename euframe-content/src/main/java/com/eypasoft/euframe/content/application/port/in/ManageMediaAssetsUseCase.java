package com.eypasoft.euframe.content.application.port.in;

public interface ManageMediaAssetsUseCase {
    void rename(long ownerId, long assetId, String filename);
    void delete(long ownerId, long assetId);
}
