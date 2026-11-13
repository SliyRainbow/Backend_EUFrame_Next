package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.domain.model.MediaKind;
import com.eypasoft.euframe.content.domain.model.UploadPurpose;
import com.eypasoft.euframe.content.domain.model.MediaUploadStatus;
import com.eypasoft.euframe.objectstorage.InitiatedUpload;
import com.eypasoft.euframe.objectstorage.StoredPart;
import com.eypasoft.euframe.objectstorage.UploadContext;
import com.eypasoft.euframe.objectstorage.UploadStrategy;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public interface MediaUploadSessionPort {

    CreatedSession create(NewSession session, UploadLimits limits);

    SessionView get(UUID sessionId, long ownerId);

    SessionView markUploading(
            UUID sessionId,
            long ownerId,
            UploadStrategy strategy,
            InitiatedUpload initiatedUpload
    );

    void recordPart(UUID sessionId, long ownerId, StoredPart part);

    void replaceParts(UUID sessionId, long ownerId, List<StoredPart> parts);

    List<StoredPart> listRecordedParts(UUID sessionId, long ownerId);

    /** 将会话标记为失败，并与终态变更一同持久化清理任务。 */
    SessionView fail(UUID sessionId, long ownerId, String code, String reason);

    /** 释放所有者已超时的活跃会话并安排清理；正在完成的会话由持久任务恢复。 */
    int expireTimedOut(long ownerId);

    /** 在完成任务持有会话锁和有效租约时登记资产；已完成的会话返回原资产标识。 */
    long complete(UUID sessionId, long ownerId, StoredMediaObject object);

    record NewSession(
            UUID sessionId,
            long ownerId,
            String storageLocationCode,
            String bucketName,
            String storageKey,
            String originalFilename,
            MediaKind mediaKind,
            String expectedMimeType,
            long expectedSize,
            Instant expiresAt,
            UUID idempotencyKey,
            UploadPurpose purpose
    ) {
        public NewSession {
            if (purpose == null) purpose = UploadPurpose.WORK;
        }

        public NewSession(
                UUID sessionId,
                long ownerId,
                String storageLocationCode,
                String bucketName,
                String storageKey,
                String originalFilename,
                MediaKind mediaKind,
                String expectedMimeType,
                long expectedSize,
                Instant expiresAt,
                UUID idempotencyKey
        ) {
            this(sessionId, ownerId, storageLocationCode, bucketName, storageKey, originalFilename,
                    mediaKind, expectedMimeType, expectedSize, expiresAt, idempotencyKey, UploadPurpose.WORK);
        }

        public NewSession(
                UUID sessionId,
                long ownerId,
                String storageLocationCode,
                String bucketName,
                String storageKey,
                String originalFilename,
                MediaKind mediaKind,
                String expectedMimeType,
                long expectedSize,
                Instant expiresAt
        ) {
            this(sessionId, ownerId, storageLocationCode, bucketName, storageKey, originalFilename,
                    mediaKind, expectedMimeType, expectedSize, expiresAt, null);
        }
    }

    record UploadLimits(int maxActiveSessions, long maxDailyBytes) { }

    record CreatedSession(SessionView session, boolean replayed) {
        public UUID sessionId() {
            return session.sessionId();
        }
    }

    record SessionView(
            UUID sessionId,
            long ownerId,
            String storageLocationCode,
            String bucketName,
            String storageKey,
            String originalFilename,
            MediaKind mediaKind,
            String expectedMimeType,
            long expectedSize,
            Instant expiresAt,
            UploadStrategy uploadStrategy,
            Long partSize,
            Integer totalParts,
            String providerUploadId,
            UUID idempotencyKey,
            Instant lastActivityAt,
            MediaUploadStatus status,
            Long assetId,
            String failureCode,
            String failureReason,
            Instant abortedAt,
            UploadPurpose purpose
    ) {
        public SessionView {
            if (purpose == null) purpose = UploadPurpose.WORK;
        }

        public SessionView(
                UUID sessionId, long ownerId, String storageLocationCode, String bucketName, String storageKey,
                String originalFilename, MediaKind mediaKind, String expectedMimeType, long expectedSize,
                Instant expiresAt, UploadStrategy uploadStrategy, Long partSize, Integer totalParts,
                String providerUploadId, UUID idempotencyKey, Instant lastActivityAt, MediaUploadStatus status,
                Long assetId, String failureCode, String failureReason, Instant abortedAt
        ) {
            this(sessionId, ownerId, storageLocationCode, bucketName, storageKey, originalFilename, mediaKind,
                    expectedMimeType, expectedSize, expiresAt, uploadStrategy, partSize, totalParts, providerUploadId,
                    idempotencyKey, lastActivityAt, status, assetId, failureCode, failureReason, abortedAt,
                    UploadPurpose.WORK);
        }

        public UploadContext uploadContext() {
            if (providerUploadId == null || partSize == null || totalParts == null) {
                throw new IllegalStateException("上传会话尚未初始化 provider 上传上下文");
            }
            return new UploadContext(
                    storageKey, providerUploadId, expectedSize, expectedMimeType, partSize, totalParts);
        }
    }

    record StoredMediaObject(
            String providerObjectId,
            String mimeType,
            long byteSize,
            String sha256,
            Integer width,
            Integer height,
            Long durationMs,
            Map<String, Object> metadata
    ) { }
}
