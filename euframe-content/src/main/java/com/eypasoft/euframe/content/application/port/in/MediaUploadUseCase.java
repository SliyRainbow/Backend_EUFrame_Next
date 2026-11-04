package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.content.domain.model.MediaKind;
import com.eypasoft.euframe.content.domain.model.MediaUploadStatus;
import com.eypasoft.euframe.content.domain.model.UploadPurpose;
import com.eypasoft.euframe.objectstorage.UploadStrategy;

import java.io.InputStream;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 媒体分片上传用例：作品素材与站内小图（头像、配图等）共用这一条管线，用途见 {@link UploadPurpose}。 */
public interface MediaUploadUseCase {

    UploadSession createSession(long actorId, UUID idempotencyKey, CreateUploadSession command);

    UploadSession getSession(UUID sessionId, long actorId);

    List<UploadedPart> listParts(UUID sessionId, long actorId);

    PartAuthorization authorizePart(UUID sessionId, long actorId, int partNumber);

    UploadedPart uploadProxyPart(
            UUID sessionId,
            long actorId,
            int partNumber,
            String contentType,
            long contentLength,
            InputStream content
    );

    CompletionResult complete(UUID sessionId, long actorId);

    UploadSession abort(UUID sessionId, long actorId);

    record CreateUploadSession(MediaKind mediaKind, String originalFilename, String mimeType, long byteSize,
                               UploadPurpose purpose) {
        public CreateUploadSession {
            if (purpose == null) purpose = UploadPurpose.WORK;
        }

        public CreateUploadSession(MediaKind mediaKind, String originalFilename, String mimeType, long byteSize) {
            this(mediaKind, originalFilename, mimeType, byteSize, UploadPurpose.WORK);
        }
    }

    record UploadSession(
            UUID sessionId,
            UploadStrategy strategy,
            String uploadMethod,
            long partSize,
            int totalParts,
            int maxConcurrency,
            Instant expiresAt,
            long expectedSize,
            MediaUploadStatus status,
            String assetId,
            String failureCode,
            String failureReason,
            boolean replayed
    ) { }

    record UploadedPart(int partNumber, long byteSize, String etag, Instant uploadedAt) { }

    record PartAuthorization(
            int partNumber,
            String url,
            String method,
            Map<String, String> headers,
            long contentLength,
            Instant expiresAt
    ) { }

    record CompletionResult(
            UUID sessionId,
            MediaUploadStatus status,
            String assetId,
            String sha256,
            String mimeType,
            long byteSize
    ) { }
}
