package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.support.MediaContentInspector;
import com.eypasoft.euframe.content.application.port.in.MediaUploadUseCase;
import com.eypasoft.euframe.content.application.port.out.MediaMalwareScanner;
import com.eypasoft.euframe.content.application.port.out.MediaUploadSessionPort;
import com.eypasoft.euframe.content.domain.model.MediaKind;
import com.eypasoft.euframe.content.domain.model.MediaUploadStatus;
import com.eypasoft.euframe.objectstorage.CompletedObject;
import com.eypasoft.euframe.objectstorage.InitiateUploadCommand;
import com.eypasoft.euframe.objectstorage.InitiatedUpload;
import com.eypasoft.euframe.objectstorage.ObjectStorageException;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderRegistry;
import com.eypasoft.euframe.objectstorage.PartUploadGrant;
import com.eypasoft.euframe.objectstorage.StorageCapability;
import com.eypasoft.euframe.objectstorage.StorageObjectRef;
import com.eypasoft.euframe.objectstorage.StoredPart;
import com.eypasoft.euframe.objectstorage.UploadStrategy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.unit.DataSize;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 投稿媒体上传编排器。
 *
 * <p>本类只负责业务状态机、配额、权限与内容安全检查；分片协议、直传签名、
 * provider complete/abort 等厂商差异全部封装在 ObjectStorageProvider SPI 中。</p>
 */
@Service
public class MediaUploadService implements MediaUploadUseCase {

    private static final DateTimeFormatter DATE_PATH = DateTimeFormatter.ofPattern("uuuu/MM/dd")
            .withZone(ZoneOffset.UTC);
    private static final Map<MediaKind, Set<String>> MIME_TYPES = Map.of(
            MediaKind.IMAGE, Set.of("image/jpeg", "image/png", "image/gif", "image/webp"),
            MediaKind.VIDEO, Set.of("video/mp4", "video/webm", "video/ogg", "video/quicktime"),
            MediaKind.AUDIO, Set.of("audio/mpeg", "audio/mp4", "audio/flac", "audio/ogg", "audio/wav", "audio/x-wav", "audio/aac"),
            MediaKind.SUBTITLE, Set.of("text/vtt", "application/x-subrip", "text/plain", "application/ttml+xml"),
            MediaKind.LYRICS, Set.of("text/plain", "application/ttml+xml"),
            MediaKind.ARCHIVE, Set.of("application/zip", "application/x-zip-compressed"),
            MediaKind.DOCUMENT, Set.of("application/pdf", "text/plain")
    );
    private static final Map<MediaKind, Long> MAX_SIZES = Map.of(
            MediaKind.IMAGE, 25L * 1024 * 1024,
            MediaKind.VIDEO, 5L * 1024 * 1024 * 1024,
            MediaKind.AUDIO, 1024L * 1024 * 1024,
            MediaKind.SUBTITLE, 10L * 1024 * 1024,
            MediaKind.LYRICS, 10L * 1024 * 1024,
            MediaKind.ARCHIVE, 2L * 1024 * 1024 * 1024,
            MediaKind.DOCUMENT, 100L * 1024 * 1024
    );

    private final MediaUploadSessionPort sessions;
    private final ObjectStorageProviderRegistry storageProviders;
    private final MediaMalwareScanner malwareScanner;
    private final Duration sessionTtl;
    private final Clock clock;
    private final MediaUploadSessionPort.UploadLimits uploadLimits;
    private final Path inspectionRoot;

    @Autowired
    public MediaUploadService(
            MediaUploadSessionPort sessions,
            ObjectStorageProviderRegistry storageProviders,
            MediaMalwareScanner malwareScanner,
            @Value("${app.content.media-upload.session-ttl:PT30M}") Duration sessionTtl,
            @Value("${app.content.media-upload.max-active-sessions-per-user:3}") int maxActiveSessions,
            @Value("${app.content.media-upload.max-daily-bytes-per-user:20GB}") DataSize maxDailyBytes,
            @Value("${app.content.media-upload.inspection-temp-path:${java.io.tmpdir}/euframe-media-inspection}")
            String inspectionRoot
    ) {
        this(sessions, storageProviders, malwareScanner, sessionTtl, Clock.systemUTC(), maxActiveSessions,
                maxDailyBytes.toBytes(), Path.of(inspectionRoot));
    }

    MediaUploadService(
            MediaUploadSessionPort sessions,
            ObjectStorageProviderRegistry storageProviders,
            MediaMalwareScanner malwareScanner,
            Duration sessionTtl,
            Clock clock,
            int maxActiveSessions,
            long maxDailyBytes,
            Path inspectionRoot
    ) {
        if (sessionTtl == null || sessionTtl.isNegative() || sessionTtl.isZero()
                || sessionTtl.compareTo(Duration.ofHours(24)) > 0) {
            throw new IllegalArgumentException("media upload session TTL must be between 1 nanosecond and 24 hours");
        }
        if (maxActiveSessions < 1 || maxActiveSessions > 100) {
            throw new IllegalArgumentException("max active upload sessions must be between 1 and 100");
        }
        if (maxDailyBytes < MAX_SIZES.get(MediaKind.VIDEO)
                || maxDailyBytes > 10L * 1024 * 1024 * 1024 * 1024) {
            throw new IllegalArgumentException("daily upload bytes must be between 5 GiB and 10 TiB");
        }
        this.sessions = sessions;
        this.storageProviders = storageProviders;
        this.malwareScanner = malwareScanner;
        this.sessionTtl = sessionTtl;
        this.clock = clock;
        this.uploadLimits = new MediaUploadSessionPort.UploadLimits(maxActiveSessions, maxDailyBytes);
        this.inspectionRoot = inspectionRoot.toAbsolutePath().normalize();
    }

    @Override
    public UploadSession createSession(long actorId, UUID idempotencyKey, CreateUploadSession command) {
        requireActor(actorId);
        if (idempotencyKey == null) throw new BusinessException("缺少 Idempotency-Key");
        validateCreate(command);
        String mimeType = normalizeMimeType(command.mimeType());
        String filename = safeFilename(command.originalFilename());
        ObjectStorageProvider storage = storageProviders.active();
        UUID sessionId = UUID.randomUUID();
        Instant now = clock.instant();
        String extension = extension(filename);
        String storageKey = "content/" + actorId + "/" + DATE_PATH.format(now) + "/" + sessionId
                + (extension.isEmpty() ? "" : "." + extension);

        MediaUploadSessionPort.CreatedSession created = sessions.create(new MediaUploadSessionPort.NewSession(
                sessionId, actorId, storage.describe().providerId(), storage.describe().bucketName(), storageKey,
                filename, command.mediaKind(), mimeType, command.byteSize(), now.plus(sessionTtl), idempotencyKey
        ), uploadLimits);
        MediaUploadSessionPort.SessionView session = created.session();
        if (created.replayed()) return view(session, true);

        try {
            InitiatedUpload initiated = storage.initiateUpload(new InitiateUploadCommand(
                    storageKey, command.byteSize(), mimeType, filename));
            session = sessions.markUploading(sessionId, actorId, storage.describe().strategy(), initiated);
            return view(session, false);
        } catch (RuntimeException exception) {
            sessions.fail(sessionId, actorId, failureCode(exception), safeFailureReason(exception));
            throw toBusinessException(exception);
        }
    }

    @Override
    public UploadSession getSession(UUID sessionId, long actorId) {
        requireActor(actorId);
        return view(sessions.get(sessionId, actorId), false);
    }

    @Override
    public List<UploadedPart> listParts(UUID sessionId, long actorId) {
        requireActor(actorId);
        MediaUploadSessionPort.SessionView session = requireUploadable(sessionId, actorId);
        ObjectStorageProvider provider = storageProviders.require(session.storageProvider());
        List<StoredPart> parts = provider.describe().supports(StorageCapability.LIST_PARTS)
                ? provider.listParts(session.uploadContext())
                : sessions.listRecordedParts(sessionId, actorId);
        sessions.replaceParts(sessionId, actorId, parts);
        return parts.stream().map(MediaUploadService::partView).toList();
    }

    @Override
    public PartAuthorization authorizePart(UUID sessionId, long actorId, int partNumber) {
        requireActor(actorId);
        MediaUploadSessionPort.SessionView session = requireUploadable(sessionId, actorId);
        ObjectStorageProvider provider = storageProviders.require(session.storageProvider());
        if (session.uploadStrategy() != UploadStrategy.DIRECT_MULTIPART
                || !provider.describe().supports(StorageCapability.BROWSER_DIRECT_UPLOAD)) {
            throw new BusinessException(409, "当前存储服务不支持浏览器直传");
        }
        long contentLength = session.uploadContext().expectedPartLength(partNumber);
        PartUploadGrant grant = provider.authorizePart(session.uploadContext(), partNumber, contentLength);
        return new PartAuthorization(partNumber, grant.url(), grant.method(), grant.headers(),
                grant.contentLength(), grant.expiresAt());
    }

    @Override
    public UploadedPart uploadProxyPart(
            UUID sessionId,
            long actorId,
            int partNumber,
            String contentType,
            long contentLength,
            InputStream content
    ) {
        requireActor(actorId);
        if (content == null) throw new BusinessException("分片内容为空");
        MediaUploadSessionPort.SessionView session = requireUploadable(sessionId, actorId);
        if (session.uploadStrategy() == UploadStrategy.DIRECT_MULTIPART) {
            throw new BusinessException(409, "直传存储必须使用分片授权地址");
        }
        String normalizedType = normalizeMimeType(contentType);
        if (!normalizedType.equals("application/octet-stream")
                && !normalizedType.equals(session.expectedMimeType())) {
            throw new BusinessException("分片 Content-Type 不正确");
        }
        ObjectStorageProvider provider = storageProviders.require(session.storageProvider());
        StoredPart part = provider.uploadProxyPart(
                session.uploadContext(), partNumber, contentLength, content);
        sessions.recordPart(sessionId, actorId, part);
        return partView(part);
    }

    @Override
    public CompletionResult complete(UUID sessionId, long actorId) {
        requireActor(actorId);
        MediaUploadSessionPort.SessionView session = sessions.get(sessionId, actorId);
        if (session.status() == MediaUploadStatus.COMPLETED) {
            return new CompletionResult(sessionId, session.status(), Long.toString(session.assetId()),
                    null, session.expectedMimeType(), session.expectedSize());
        }
        if (session.status() != MediaUploadStatus.UPLOADING && session.status() != MediaUploadStatus.UPLOADED) {
            throw new BusinessException(409, "上传会话当前状态不允许完成：" + session.status());
        }
        ObjectStorageProvider provider = storageProviders.require(session.storageProvider());
        CompletedObject completed = null;
        try {
            completed = provider.completeUpload(session.uploadContext());
            sessions.markUploaded(sessionId, actorId);
            MediaUploadSessionPort.StoredMediaObject inspected = inspect(provider, session, completed.object());
            long assetId = sessions.complete(sessionId, actorId, inspected);
            provider.confirmRegistration(completed.object());
            return new CompletionResult(sessionId, MediaUploadStatus.COMPLETED, Long.toString(assetId),
                    inspected.sha256(), inspected.mimeType(), inspected.byteSize());
        } catch (RuntimeException exception) {
            // multipart complete 后对象已经可见；检查失败必须删除，避免恶意/格式错误对象长期留存。
            if (completed != null) {
                try {
                    provider.deleteObject(completed.object());
                } catch (RuntimeException cleanupFailure) {
                    exception.addSuppressed(cleanupFailure);
                }
            }
            sessions.fail(sessionId, actorId, failureCode(exception), safeFailureReason(exception));
            throw toBusinessException(exception);
        }
    }

    @Override
    public UploadSession abort(UUID sessionId, long actorId) {
        requireActor(actorId);
        MediaUploadSessionPort.SessionView session = sessions.get(sessionId, actorId);
        if (session.status() == MediaUploadStatus.COMPLETED) {
            throw new BusinessException(409, "已完成上传不能通过取消会话删除资产");
        }
        if (session.status() == MediaUploadStatus.ABORTED) return view(session, false);
        if (session.providerUploadId() != null) {
            ObjectStorageProvider provider = storageProviders.require(session.storageProvider());
            try {
                provider.abortUpload(session.uploadContext());
            } catch (ObjectStorageException exception) {
                if (exception.kind() != ObjectStorageException.ErrorKind.UPLOAD_NOT_FOUND) throw exception;
            }
        }
        return view(sessions.abort(sessionId, actorId), false);
    }

    private MediaUploadSessionPort.StoredMediaObject inspect(
            ObjectStorageProvider provider,
            MediaUploadSessionPort.SessionView session,
            StorageObjectRef object
    ) {
        Path temporary = null;
        try {
            Files.createDirectories(inspectionRoot);
            temporary = Files.createTempFile(inspectionRoot, "media-", ".inspect");
            MediaContentInspector.Inspection inspection;
            try (InputStream content = provider.openObjectForInspection(object)) {
                inspection = MediaContentInspector.inspectToFile(
                        content, temporary, session.expectedSize(), session.expectedMimeType());
            }
            if (!MIME_TYPES.get(session.mediaKind()).contains(inspection.mimeType())) {
                throw new BusinessException("文件真实格式与声明的媒体类型不一致");
            }
            MediaMalwareScanner.ScanResult scan;
            try (InputStream content = Files.newInputStream(temporary)) {
                scan = malwareScanner.scan(content, new MediaMalwareScanner.ScanRequest(
                        session.storageKey(), inspection.mimeType(), inspection.byteSize(), inspection.sha256()));
            }
            return new MediaUploadSessionPort.StoredMediaObject(
                    object.providerObjectId(), inspection.mimeType(), inspection.byteSize(), inspection.sha256(),
                    null, null, null, Map.of(
                    "inspection", "provider-stream-signature-v1",
                    "uploadStrategy", session.uploadStrategy().name(),
                    "malwareScanEngine", scan.engine(),
                    "malwareScanStatus", scan.status()
            ));
        } catch (IOException exception) {
            throw new IllegalStateException("媒体对象检查失败", exception);
        } finally {
            if (temporary != null) MediaContentInspector.deleteQuietly(temporary);
        }
    }

    private MediaUploadSessionPort.SessionView requireUploadable(UUID sessionId, long actorId) {
        MediaUploadSessionPort.SessionView session = sessions.get(sessionId, actorId);
        if (session.status() != MediaUploadStatus.UPLOADING) {
            throw new BusinessException(409, "上传会话当前状态不允许上传分片：" + session.status());
        }
        if (!clock.instant().isBefore(session.expiresAt())) {
            sessions.expireTimedOut(actorId);
            throw new BusinessException(410, "上传会话已过期");
        }
        return session;
    }

    private static UploadSession view(MediaUploadSessionPort.SessionView session, boolean replayed) {
        long partSize = session.partSize() == null ? 0 : session.partSize();
        int totalParts = session.totalParts() == null ? 0 : session.totalParts();
        return new UploadSession(
                session.sessionId(), session.uploadStrategy(),
                session.uploadStrategy() == UploadStrategy.DIRECT_MULTIPART ? "DIRECT_PUT" : "PROXY_PUT",
                partSize, totalParts, 3, session.expiresAt(), session.expectedSize(), session.status(),
                session.assetId() == null ? null : Long.toString(session.assetId()),
                session.failureCode(), session.failureReason(), replayed
        );
    }

    private static UploadedPart partView(StoredPart part) {
        return new UploadedPart(part.partNumber(), part.byteSize(), part.etag(), part.uploadedAt());
    }

    private static void requireActor(long actorId) {
        if (actorId <= 0) throw new BusinessException(401, "请先登录");
    }

    private static void validateCreate(CreateUploadSession command) {
        if (command == null || command.mediaKind() == null) throw new BusinessException("缺少媒体类型");
        Set<String> allowedTypes = MIME_TYPES.get(command.mediaKind());
        if (allowedTypes == null) throw new BusinessException("当前上传接口暂不支持该媒体类型");
        String mimeType = normalizeMimeType(command.mimeType());
        if (!allowedTypes.contains(mimeType)) throw new BusinessException("媒体 MIME 类型不在允许列表中");
        long maxSize = MAX_SIZES.get(command.mediaKind());
        if (command.byteSize() <= 0 || command.byteSize() > maxSize) {
            throw new BusinessException("媒体大小无效或超过该类型上限");
        }
    }

    private static String normalizeMimeType(String value) {
        if (value == null || value.isBlank()) throw new BusinessException("MIME 类型不能为空");
        int semicolon = value.indexOf(';');
        String normalized = (semicolon >= 0 ? value.substring(0, semicolon) : value)
                .trim().toLowerCase(Locale.ROOT);
        if (!normalized.matches("[a-z0-9!#$&^_.+-]+/[a-z0-9!#$&^_.+-]+")) {
            throw new BusinessException("MIME 类型格式不正确");
        }
        return normalized;
    }

    private static String safeFilename(String value) {
        if (value == null || value.isBlank()) return "upload";
        String normalized = value.trim();
        if (normalized.length() > 255 || normalized.contains("/") || normalized.contains("\\")
                || normalized.contains("..")) {
            throw new BusinessException("原始文件名不安全或过长");
        }
        return normalized;
    }

    private static String extension(String filename) {
        int dot = filename.lastIndexOf('.');
        if (dot < 0 || dot == filename.length() - 1) return "";
        String value = filename.substring(dot + 1).toLowerCase(Locale.ROOT);
        return value.matches("[a-z0-9]{1,10}") ? value : "";
    }

    private static String failureCode(RuntimeException exception) {
        if (exception instanceof ObjectStorageException storage) {
            return "STORAGE_" + storage.kind().name();
        }
        if (exception instanceof BusinessException) return "MEDIA_VALIDATION_FAILED";
        return "MEDIA_PROCESSING_FAILED";
    }

    private static String safeFailureReason(RuntimeException exception) {
        String reason = exception instanceof BusinessException ? exception.getMessage() : "媒体存储或检查失败";
        if (reason == null || reason.isBlank()) return "媒体上传失败";
        return reason.length() <= 500 ? reason : reason.substring(0, 500);
    }

    private static RuntimeException toBusinessException(RuntimeException exception) {
        if (exception instanceof BusinessException) return exception;
        if (exception instanceof ObjectStorageException storage) {
            int code = storage.kind() == ObjectStorageException.ErrorKind.PARTS_INCONSISTENT ? 409 : 502;
            return new BusinessException(code, storage.kind() == ObjectStorageException.ErrorKind.PARTS_INCONSISTENT
                    ? "上传分片不完整或大小不一致" : "对象存储服务暂时不可用");
        }
        return exception;
    }
}
