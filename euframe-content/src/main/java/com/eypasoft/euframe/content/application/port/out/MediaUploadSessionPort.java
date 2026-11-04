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

    SessionView markUploaded(UUID sessionId, long ownerId);

    SessionView abort(UUID sessionId, long ownerId);

    SessionView fail(UUID sessionId, long ownerId, String code, String reason);

    int expireTimedOut(long ownerId);

    /** Claim-free, idempotent cleanup queue for provider-side multipart uploads already marked EXPIRED. */
    List<SessionView> findExpiredRemoteUploads(int limit);

    void markRemoteCleanupComplete(UUID sessionId);

    /** @deprecated 旧的整文件代理上传兼容入口；新流程使用 {@link #markUploading}. */
    @Deprecated(forRemoval = false)
    ClaimedSession claim(UUID sessionId, long ownerId);

    long complete(UUID sessionId, long ownerId, StoredMediaObject object);

    /** @deprecated 旧 service 兼容入口；新流程应提供稳定的失败代码。 */
    @Deprecated(forRemoval = false)
    default void fail(UUID sessionId, long ownerId, String reason) {
        fail(sessionId, ownerId, "UPLOAD_FAILED", reason);
    }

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

    record ClaimedSession(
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
            MediaUploadStatus status,
            Long assetId
    ) { }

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
