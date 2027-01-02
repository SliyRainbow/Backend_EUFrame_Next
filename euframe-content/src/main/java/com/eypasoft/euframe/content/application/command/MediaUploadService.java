package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.content.application.support.MediaContentInspector;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.UploadCategory;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.content.application.port.in.MediaUploadUseCase;
import com.eypasoft.euframe.content.application.port.out.MediaUploadSessionPort;
import com.eypasoft.euframe.content.application.port.out.MediaUploadWorkPort;
import com.eypasoft.euframe.content.domain.model.MediaUploadStatus;
import com.eypasoft.euframe.objectstorage.InitiateUploadCommand;
import com.eypasoft.euframe.objectstorage.InitiatedUpload;
import com.eypasoft.euframe.objectstorage.ObjectStorageException;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderRegistry;
import com.eypasoft.euframe.objectstorage.PartUploadGrant;
import com.eypasoft.euframe.objectstorage.StorageCapability;
import com.eypasoft.euframe.objectstorage.StoredPart;
import com.eypasoft.euframe.objectstorage.UploadStrategy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.unit.DataSize;

import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * 投稿媒体上传编排器。
 *
 * <p>本类只负责业务状态机、配额、权限与内容安全检查；分片协议、直传签名、
 * provider complete/abort 等厂商差异全部封装在 ObjectStorageProvider SPI 中。</p>
 */
@Service
public class MediaUploadService implements MediaUploadUseCase {
    private static final Logger log = LoggerFactory.getLogger(MediaUploadService.class);

    private static final DateTimeFormatter DATE_PATH = DateTimeFormatter.ofPattern("uuuu/MM/dd")
            .withZone(ZoneOffset.UTC);
    /** 每日配额至少容得下一个缺省上限的视频 */
    private static final long MIN_DAILY_BYTES = 5L * 1024 * 1024 * 1024;

    private final MediaUploadSessionPort sessions;
    private final ObjectStorageProviderRegistry storageProviders;
    private final Duration sessionTtl;
    private final Clock clock;
    private final MediaUploadSessionPort.UploadLimits uploadLimits;
    private final MediaUploadWorkPort work;
    private final MediaUploadWorker worker;
    private final MediaUploadLeaseGuard leases;
    private final MediaUploadPolicyValidator uploadPolicy;

    @Autowired
    public MediaUploadService(
            MediaUploadSessionPort sessions,
            ObjectStorageProviderRegistry storageProviders,
            MediaUploadWorkPort work,
            MediaUploadWorker worker, MediaUploadLeaseGuard leases,
            MediaUploadPolicyValidator uploadPolicy,
            @Value("${app.content.media-upload.session-ttl:PT30M}") Duration sessionTtl,
            @Value("${app.content.media-upload.max-active-sessions-per-user:3}") int maxActiveSessions,
            @Value("${app.content.media-upload.max-daily-bytes-per-user:20GB}") DataSize maxDailyBytes
    ) {
        this(sessions, storageProviders, work, worker, leases, uploadPolicy, sessionTtl, Clock.systemUTC(), maxActiveSessions,
                maxDailyBytes.toBytes());
    }

    MediaUploadService(
            MediaUploadSessionPort sessions,
            ObjectStorageProviderRegistry storageProviders,
            MediaUploadWorkPort work,
            MediaUploadWorker worker, MediaUploadLeaseGuard leases,
            MediaUploadPolicyValidator uploadPolicy,
            Duration sessionTtl,
            Clock clock,
            int maxActiveSessions,
            long maxDailyBytes
    ) {
        if (sessionTtl == null || sessionTtl.isNegative() || sessionTtl.isZero()
                || sessionTtl.compareTo(Duration.ofHours(24)) > 0) {
            throw new IllegalArgumentException("media upload session TTL must be between 1 nanosecond and 24 hours");
        }
        if (maxActiveSessions < 1 || maxActiveSessions > 100) {
            throw new IllegalArgumentException("max active upload sessions must be between 1 and 100");
        }
        if (maxDailyBytes < MIN_DAILY_BYTES
                || maxDailyBytes > 10L * 1024 * 1024 * 1024 * 1024) {
            throw new IllegalArgumentException("daily upload bytes must be between 5 GiB and 10 TiB");
        }
        this.sessions = sessions;
        this.work = work;
        this.worker = worker;
        this.leases = leases;
        this.uploadPolicy = uploadPolicy;
        this.storageProviders = storageProviders;
        this.sessionTtl = sessionTtl;
        this.clock = clock;
        this.uploadLimits = new MediaUploadSessionPort.UploadLimits(maxActiveSessions, maxDailyBytes);
    }

    @Override
    public UploadSession createSession(long actorId, UUID idempotencyKey, CreateUploadSession command) {
        AuthenticatedPrincipals.requireActorId(actorId);
        if (idempotencyKey == null) throw new BusinessException("缺少 Idempotency-Key");
        if (command == null) throw new BusinessException("缺少媒体类型");
        String filename = safeFilename(command.originalFilename());
        UploadCategory.Format format = uploadPolicy.validate(command.mediaKind(), command.purpose(), filename, command.byteSize());
        // 类型按扩展名定，不信浏览器报的（.7z、.lrc 常报空串或 octet-stream）；真实内容完成时再按文件头核一遍
        String mimeType = format.canonicalMimeType();
        ObjectStorageProvider storage = storageProviders.active();
        if (!storage.describe().supports(StorageCapability.LOCAL_BYTES)) {
            if (storage.describe().strategy() != UploadStrategy.DIRECT_MULTIPART
                    || !storage.describe().supports(StorageCapability.BOUNDED_PREFIX_READ)) {
                throw new BusinessException(503, "storage.direct_upload_required", "当前存储不支持客户端直传及有限范围校验");
            }
            if (MediaContentInspector.requiresCompleteContent(mimeType) && command.byteSize() > UploadedMediaInspector.MAX_REMOTE_TEXT_BYTES) {
                throw new BusinessException(400, "upload.text_too_large", "文本附件最多 4 MiB");
            }
        }
        UUID sessionId = UUID.randomUUID();
        Instant now = clock.instant();
        String storageKey = "content/" + actorId + "/" + DATE_PATH.format(now) + "/" + sessionId + "." + format.extension();

        MediaUploadSessionPort.CreatedSession created = sessions.create(new MediaUploadSessionPort.NewSession(
                sessionId, actorId, storage.describe().locationCode(), storage.describe().bucketName(), storageKey,
                filename, command.mediaKind(), mimeType, command.byteSize(), now.plus(sessionTtl), idempotencyKey,
                command.purpose()
        ), uploadLimits);
        MediaUploadSessionPort.SessionView session = created.session();
        if (created.replayed()) {
            if (session.status() != MediaUploadStatus.COMPLETED) uploadPolicy.validate(session);
            return view(session, true);
        }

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
        AuthenticatedPrincipals.requireActorId(actorId);
        return view(sessions.get(sessionId, actorId), false);
    }

    @Override
    public List<UploadedPart> listParts(UUID sessionId, long actorId) {
        AuthenticatedPrincipals.requireActorId(actorId);
        var operation = work.beginPart(sessionId, actorId, "list");
        try (var lease = leases.watch(operation)) {
        MediaUploadSessionPort.SessionView session = requireUploadable(sessionId, actorId);
        ObjectStorageProvider provider = storageProviders.require(session.storageLocationCode());
        boolean providerListsParts = provider.describe().supports(StorageCapability.LIST_PARTS);
        List<StoredPart> parts = providerListsParts
                ? provider.listParts(session.uploadContext())
                : sessions.listRecordedParts(sessionId, actorId);
        lease.check();
        if (providerListsParts) {
            work.replaceParts(operation, parts);
        }
        return parts.stream().map(MediaUploadService::partView).toList();
        } finally { work.endPart(operation); }
    }

    @Override
    public PartAuthorization authorizePart(UUID sessionId, long actorId, int partNumber) {
        AuthenticatedPrincipals.requireActorId(actorId);
        MediaUploadSessionPort.SessionView session = requireUploadable(sessionId, actorId);
        ObjectStorageProvider provider = storageProviders.require(session.storageLocationCode());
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
        AuthenticatedPrincipals.requireActorId(actorId);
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
        ObjectStorageProvider provider = storageProviders.require(session.storageLocationCode());
        var operation = work.beginPart(sessionId, actorId, "part:" + partNumber);
        try (var lease = leases.watch(operation)) {
        StoredPart part = provider.uploadProxyPart(
                session.uploadContext(), partNumber, contentLength, content);
        lease.check();
        work.recordPart(operation, part);
        return partView(part);
        } finally { work.endPart(operation); }
    }

    @Override
    public CompletionResult complete(UUID sessionId, long actorId) {
        AuthenticatedPrincipals.requireActorId(actorId);
        MediaUploadSessionPort.SessionView session = sessions.get(sessionId, actorId);
        if (session.status() == MediaUploadStatus.COMPLETED) {
            return new CompletionResult(sessionId, session.status(), Long.toString(session.assetId()),
                    null, session.expectedMimeType(), session.expectedSize());
        }
        var claim = work.beginCompletion(sessionId, actorId);
        if (claim.isEmpty()) {
            var current = sessions.get(sessionId, actorId);
            return new CompletionResult(sessionId, current.status(), current.assetId() == null ? null : Long.toString(current.assetId()), null,
                    current.expectedMimeType(), current.expectedSize());
        }
        return worker.complete(claim.get());
    }

    @Override
    public UploadSession abort(UUID sessionId, long actorId) {
        AuthenticatedPrincipals.requireActorId(actorId);
        MediaUploadSessionPort.SessionView session = sessions.get(sessionId, actorId);
        if (session.status() == MediaUploadStatus.COMPLETED) {
            throw new BusinessException(409, "已完成上传不能通过取消会话删除资产");
        }
        work.requestCleanup(sessionId, actorId, true, "USER_ABORTED");
        session = sessions.get(sessionId, actorId);
        return view(session, false);
    }

    private MediaUploadSessionPort.SessionView requireUploadable(UUID sessionId, long actorId) {
        MediaUploadSessionPort.SessionView session = sessions.get(sessionId, actorId);
        if (session.status() == MediaUploadStatus.EXPIRED) throw new BusinessException(410, "上传会话已过期");
        if (session.status() != MediaUploadStatus.UPLOADING) {
            throw new BusinessException(409, "上传会话当前状态不允许上传分片：" + session.status());
        }
        if (!clock.instant().isBefore(session.expiresAt())) {
            sessions.expireTimedOut(actorId);
            throw new BusinessException(410, "上传会话已过期");
        }
        uploadPolicy.validate(session);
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

    /** 代理分片请求的 Content-Type */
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
