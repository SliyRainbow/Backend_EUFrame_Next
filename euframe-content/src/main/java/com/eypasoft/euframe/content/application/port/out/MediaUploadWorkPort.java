package com.eypasoft.euframe.content.application.port.out;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Short, transactional state changes for recoverable media work. No remote I/O inside implementations. */
public interface MediaUploadWorkPort {
    Optional<Work> beginCompletion(UUID sessionId, long ownerId);
    void requestCleanup(UUID sessionId, long ownerId, boolean abort, String errorCode);
    PartLease beginPart(UUID sessionId, long ownerId, String operationKey);
    void endPart(PartLease lease);
    void recordPart(PartLease lease, com.eypasoft.euframe.objectstorage.StoredPart part);
    void replaceParts(PartLease lease, List<com.eypasoft.euframe.objectstorage.StoredPart> parts);
    boolean renewPart(PartLease lease, Duration duration);
    boolean renewWork(Work work, Duration duration);
    void rememberObject(Work work, String providerObjectId);
    long registerAsset(Work work, MediaUploadSessionPort.StoredMediaObject object);
    void finish(Work work);
    void retry(Work work, String errorCode);
    void reject(Work work, String errorCode);
    void resumeUploading(Work work);
    List<Work> claim(int limit);
    int enqueueExpired(int limit);

    enum Action { COMPLETE, CLEANUP, CONFIRM }
    record Work(UUID sessionId, long ownerId, Action action, UUID token, String providerObjectId) { }
    record PartLease(UUID sessionId, long ownerId, String operationKey, UUID token) { }
}
