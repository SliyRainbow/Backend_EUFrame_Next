package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.out.MediaUploadSessionPort;
import com.eypasoft.euframe.content.domain.model.MediaKind;
import com.eypasoft.euframe.content.domain.model.MediaUploadStatus;
import com.eypasoft.euframe.content.domain.model.UploadPurpose;
import com.eypasoft.euframe.objectstorage.InitiatedUpload;
import com.eypasoft.euframe.objectstorage.StoredPart;
import com.eypasoft.euframe.objectstorage.UploadStrategy;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;

@Repository
public class JdbcMediaUploadSessionAdapter implements MediaUploadSessionPort {

    private static final String SESSION_COLUMNS = """
            session_id, owner_id, storage_location_code, bucket_name, storage_key, original_filename,
            media_kind, expected_mime_type, expected_size, expires_at, upload_strategy, part_size,
            total_parts, provider_upload_id, idempotency_key, last_activity_at, status, asset_id,
            failure_code, failure_reason, aborted_at, purpose
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final com.eypasoft.euframe.common.service.BusinessClock businessClock;

    @Autowired
    public JdbcMediaUploadSessionAdapter(NamedParameterJdbcTemplate jdbc, ObjectMapper objectMapper,
                                        com.eypasoft.euframe.common.service.BusinessClock businessClock) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.businessClock = businessClock;
    }

    public JdbcMediaUploadSessionAdapter(NamedParameterJdbcTemplate jdbc, ObjectMapper objectMapper) {
        this(jdbc, objectMapper, new com.eypasoft.euframe.common.service.BusinessClock() {
            public Instant now() { return Instant.now(); }
            public java.time.LocalDate today() { return java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")); }
            public Instant startOfDay(java.time.LocalDate date) { return date.atStartOfDay(java.time.ZoneId.of("Asia/Shanghai")).toInstant(); }
        });
    }

    @Override
    @Transactional
    public CreatedSession create(NewSession session, UploadLimits limits) {
        validateNewSession(session, limits);
        lockOwner(session.ownerId());
        expireTimedOutInternal(session.ownerId());

        if (session.idempotencyKey() != null) {
            SessionView existing = findByIdempotencyKey(session.ownerId(), session.idempotencyKey());
            if (existing != null) return replay(session, existing);
        }

        Map<String, Object> usage = jdbc.queryForMap("""
                SELECT
                    count(*) FILTER (WHERE status IN ('CREATED', 'UPLOADING', 'UPLOADED', 'COMPLETING')) AS active_sessions,
                    COALESCE(sum(expected_size) FILTER (
                        WHERE created_at >= :startOfDay
                          AND status NOT IN ('FAILED', 'EXPIRED', 'ABORTED')
                    ), 0) AS daily_reserved_bytes
                FROM content.media_upload_session
                WHERE owner_id = :ownerId
                """, Map.of("ownerId", session.ownerId(), "startOfDay", java.sql.Timestamp.from(businessClock.startOfDay(businessClock.today()))));
        long activeSessions = ((Number) usage.get("active_sessions")).longValue();
        long dailyReservedBytes = ((Number) usage.get("daily_reserved_bytes")).longValue();
        if (activeSessions >= limits.maxActiveSessions()) {
            throw new BusinessException(429, "活跃上传会话数量已达上限");
        }
        if (dailyReservedBytes >= limits.maxDailyBytes()
                || session.expectedSize() > limits.maxDailyBytes() - dailyReservedBytes) {
            throw new BusinessException(429, "今日媒体上传额度已用尽");
        }

        List<SessionView> inserted = jdbc.query("""
                INSERT INTO content.media_upload_session (
                    session_id, owner_id, storage_location_code, bucket_name, storage_key, original_filename,
                    media_kind, expected_mime_type, expected_size, expires_at, idempotency_key, purpose
                ) VALUES (
                    :sessionId, :ownerId, :locationCode, :bucket, :storageKey, :filename,
                    :kind, :mimeType, :size, :expiresAt, :idempotencyKey, :purpose
                )
                ON CONFLICT (owner_id, idempotency_key) WHERE idempotency_key IS NOT NULL DO NOTHING
                RETURNING
                """ + SESSION_COLUMNS, sessionParameters(session), this::mapSession);
        if (!inserted.isEmpty()) return new CreatedSession(inserted.getFirst(), false);

        SessionView existing = findByIdempotencyKey(session.ownerId(), session.idempotencyKey());
        if (existing == null) throw new BusinessException(409, "上传会话创建冲突，请重试");
        return replay(session, existing);
    }

    @Override
    @Transactional(readOnly = true)
    public SessionView get(UUID sessionId, long ownerId) {
        return requireOwned(sessionId, ownerId, false);
    }

    @Override
    @Transactional
    public SessionView markUploading(
            UUID sessionId,
            long ownerId,
            UploadStrategy strategy,
            InitiatedUpload initiatedUpload
    ) {
        if (strategy == null || initiatedUpload == null) throw new BusinessException("缺少 provider 上传信息");
        expireSessionIfTimedOut(sessionId, ownerId);
        var layout = initiatedUpload.layout();
        MapSqlParameterSource parameters = ownerSessionParameters(sessionId, ownerId)
                .addValue("strategy", strategy.name())
                .addValue("providerUploadId", initiatedUpload.providerUploadId())
                .addValue("partSize", layout.partSize())
                .addValue("totalParts", layout.totalParts());
        List<SessionView> updated = jdbc.query("""
                UPDATE content.media_upload_session
                SET status = 'UPLOADING', upload_strategy = :strategy, provider_upload_id = :providerUploadId,
                    part_size = :partSize, total_parts = :totalParts, last_activity_at = CURRENT_TIMESTAMP,
                    failure_code = NULL, failure_reason = NULL, version = version + 1
                WHERE session_id = :sessionId AND owner_id = :ownerId AND status = 'CREATED'
                  AND expires_at > CURRENT_TIMESTAMP
                RETURNING
                """ + SESSION_COLUMNS, parameters, this::mapSession);
        if (!updated.isEmpty()) return updated.getFirst();

        SessionView current = requireOwned(sessionId, ownerId, false);
        if (current.status() == MediaUploadStatus.UPLOADING
                && current.uploadStrategy() == strategy
                && Objects.equals(current.providerUploadId(), initiatedUpload.providerUploadId())
                && Objects.equals(current.partSize(), layout.partSize())
                && Objects.equals(current.totalParts(), layout.totalParts())) {
            return current;
        }
        throw stateConflict(current);
    }

    @Override
    @Transactional
    public void recordPart(UUID sessionId, long ownerId, StoredPart part) {
        if (part == null) throw new BusinessException("缺少上传分片信息");
        SessionView session = requireMutableUpload(sessionId, ownerId, true);
        validatePart(session, part);
        upsertPart(sessionId, part);
        touch(sessionId, ownerId);
    }

    @Override
    @Transactional
    public void replaceParts(UUID sessionId, long ownerId, List<StoredPart> parts) {
        if (parts == null) throw new BusinessException("缺少上传分片列表");
        SessionView session = requireMutableUpload(sessionId, ownerId, true);
        Set<Integer> partNumbers = new HashSet<>();
        for (StoredPart part : parts) {
            if (part == null || !partNumbers.add(part.partNumber())) {
                throw new BusinessException("上传分片列表包含空值或重复编号");
            }
            validatePart(session, part);
        }
        jdbc.update("DELETE FROM content.media_upload_part WHERE session_id = :sessionId",
                Map.of("sessionId", sessionId));
        for (StoredPart part : parts) upsertPart(sessionId, part);
        touch(sessionId, ownerId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<StoredPart> listRecordedParts(UUID sessionId, long ownerId) {
        requireOwned(sessionId, ownerId, false);
        return jdbc.query("""
                SELECT part_number, byte_size, etag, uploaded_at
                FROM content.media_upload_part
                WHERE session_id = :sessionId
                ORDER BY part_number
                """, Map.of("sessionId", sessionId), this::mapPart);
    }

    @Override
    @Transactional
    public SessionView markUploaded(UUID sessionId, long ownerId) {
        expireSessionIfTimedOut(sessionId, ownerId);
        List<SessionView> updated = jdbc.query("""
                UPDATE content.media_upload_session
                SET status = 'UPLOADED', uploaded_at = COALESCE(uploaded_at, CURRENT_TIMESTAMP),
                    last_activity_at = CURRENT_TIMESTAMP, version = version + 1
                WHERE session_id = :sessionId AND owner_id = :ownerId AND status = 'UPLOADING'
                  AND expires_at > CURRENT_TIMESTAMP
                RETURNING
                """ + SESSION_COLUMNS, ownerSessionParameters(sessionId, ownerId), this::mapSession);
        if (!updated.isEmpty()) return updated.getFirst();

        SessionView current = requireOwned(sessionId, ownerId, false);
        if (current.status() == MediaUploadStatus.UPLOADED) return current;
        throw stateConflict(current);
    }

    @Override
    @Transactional
    public SessionView abort(UUID sessionId, long ownerId) {
        List<SessionView> updated = jdbc.query("""
                UPDATE content.media_upload_session
                SET status = 'ABORTED', aborted_at = CURRENT_TIMESTAMP, last_activity_at = CURRENT_TIMESTAMP,
                    version = version + 1
                WHERE session_id = :sessionId AND owner_id = :ownerId
                  AND status IN ('CREATED', 'UPLOADING', 'UPLOADED')
                RETURNING
                """ + SESSION_COLUMNS, ownerSessionParameters(sessionId, ownerId), this::mapSession);
        if (!updated.isEmpty()) return updated.getFirst();

        SessionView current = requireOwned(sessionId, ownerId, false);
        if (current.status() == MediaUploadStatus.ABORTED) return current;
        throw stateConflict(current);
    }

    @Override
    @Transactional
    public SessionView fail(UUID sessionId, long ownerId, String code, String reason) {
        String safeCode = requiredText(code, 64, "失败代码不能为空或超过 64 个字符");
        String safeReason = requiredText(reason, 500, "失败原因不能为空或超过 500 个字符");
        MapSqlParameterSource parameters = ownerSessionParameters(sessionId, ownerId)
                .addValue("code", safeCode)
                .addValue("reason", safeReason);
        List<SessionView> updated = jdbc.query("""
                UPDATE content.media_upload_session
                SET status = 'FAILED', failure_code = :code, failure_reason = :reason,
                    last_activity_at = CURRENT_TIMESTAMP, version = version + 1
                WHERE session_id = :sessionId AND owner_id = :ownerId
                  AND status IN ('CREATED', 'UPLOADING', 'UPLOADED')
                RETURNING
                """ + SESSION_COLUMNS, parameters, this::mapSession);
        if (!updated.isEmpty()) return updated.getFirst();

        SessionView current = requireOwned(sessionId, ownerId, false);
        if (current.status() == MediaUploadStatus.FAILED) return current;
        throw stateConflict(current);
    }

    @Override
    @Transactional
    public int expireTimedOut(long ownerId) {
        if (ownerId <= 0) throw new BusinessException("上传会话所有者无效");
        lockOwner(ownerId);
        return expireTimedOutInternal(ownerId);
    }

    @Override
    @Transactional
    public List<SessionView> findExpiredRemoteUploads(int limit) {
        int batchSize = Math.max(1, Math.min(limit, 100));
        // Reconcile globally as well as on owner-driven requests. Existing cleanup candidates remain
        // retriable until aborted_at is written after a successful provider abort.
        jdbc.update("""
                UPDATE content.media_upload_session
                SET status='EXPIRED', last_activity_at=CURRENT_TIMESTAMP, version=version+1
                WHERE status IN ('CREATED','UPLOADING','UPLOADED') AND expires_at<=CURRENT_TIMESTAMP
                """, Map.of());
        return jdbc.query("""
                SELECT 
                """ + SESSION_COLUMNS + """
                FROM content.media_upload_session
                WHERE status='EXPIRED' AND provider_upload_id IS NOT NULL AND aborted_at IS NULL
                ORDER BY expires_at, session_id LIMIT :limit
                """, Map.of("limit", batchSize), this::mapSession);
    }

    @Override
    @Transactional
    public void markRemoteCleanupComplete(UUID sessionId) {
        jdbc.update("""
                UPDATE content.media_upload_session
                SET aborted_at=COALESCE(aborted_at,CURRENT_TIMESTAMP), last_activity_at=CURRENT_TIMESTAMP, version=version+1
                WHERE session_id=:sessionId AND status='EXPIRED'
                """, Map.of("sessionId", sessionId));
    }

    @Override
    @Transactional
    public ClaimedSession claim(UUID sessionId, long ownerId) {
        expireSessionIfTimedOut(sessionId, ownerId);
        List<SessionView> claimed = jdbc.query("""
                UPDATE content.media_upload_session
                SET status = 'UPLOADING', last_activity_at = CURRENT_TIMESTAMP,
                    failure_code = NULL, failure_reason = NULL, version = version + 1
                WHERE session_id = :sessionId AND owner_id = :ownerId AND status = 'CREATED'
                  AND expires_at > CURRENT_TIMESTAMP
                RETURNING
                """ + SESSION_COLUMNS, ownerSessionParameters(sessionId, ownerId), this::mapSession);
        if (!claimed.isEmpty()) return toClaimedSession(claimed.getFirst());
        throw stateConflict(requireOwned(sessionId, ownerId, false));
    }

    @Override
    @Transactional
    public long complete(UUID sessionId, long ownerId, StoredMediaObject object) {
        if (object == null) throw new BusinessException("缺少已存储媒体对象信息");
        expireSessionIfTimedOut(sessionId, ownerId);
        SessionView session = requireOwned(sessionId, ownerId, true);
        if (session.status() == MediaUploadStatus.COMPLETED) return session.assetId();
        boolean legacyUploading = session.status() == MediaUploadStatus.UPLOADING
                && session.uploadStrategy() == null;
        if (session.status() != MediaUploadStatus.UPLOADED && session.status() != MediaUploadStatus.COMPLETING
                && !legacyUploading) {
            throw stateConflict(session);
        }

        try {
            MapSqlParameterSource asset = new MapSqlParameterSource()
                    .addValue("ownerId", ownerId)
                    .addValue("locationCode", session.storageLocationCode())
                    .addValue("bucket", session.bucketName())
                    .addValue("storageKey", session.storageKey())
                    .addValue("providerObjectId", object.providerObjectId())
                    .addValue("filename", session.originalFilename())
                    .addValue("kind", session.mediaKind().name())
                    .addValue("mimeType", object.mimeType())
                    .addValue("size", object.byteSize())
                    .addValue("sha256", object.sha256())
                    .addValue("width", object.width())
                    .addValue("height", object.height())
                    .addValue("durationMs", object.durationMs())
                    .addValue("metadata", metadataJson(object))
                    // 公开展示的站内小图（头像、配图……）存好即是公开素材；作品素材随作品发布才可见
                    .addValue("publiclyReadable", session.purpose().publiclyReadable());
            Long assetId = jdbc.queryForObject("""
                    INSERT INTO content.media_asset (
                        owner_id, storage_location_code, bucket_name, storage_key, provider_object_id, original_filename,
                        media_kind, mime_type, byte_size, sha256, width, height, duration_ms, status, metadata,
                        publicly_readable
                    ) VALUES (
                        :ownerId, :locationCode, :bucket, :storageKey, :providerObjectId, :filename,
                        :kind, :mimeType, :size, :sha256, :width, :height, :durationMs, 'READY', CAST(:metadata AS jsonb),
                        :publiclyReadable
                    ) RETURNING id
                    """, asset, Long.class);
            if (assetId == null) throw new IllegalStateException("PostgreSQL 未返回媒体资产 ID");
            int updated = jdbc.update("""
                    UPDATE content.media_upload_session
                    SET status = 'COMPLETED', asset_id = :assetId,
                        uploaded_at = COALESCE(uploaded_at, CURRENT_TIMESTAMP), completed_at = CURRENT_TIMESTAMP,
                        last_activity_at = CURRENT_TIMESTAMP, version = version + 1
                    WHERE session_id = :sessionId AND owner_id = :ownerId
                      AND (status IN ('UPLOADED','COMPLETING') OR (status = 'UPLOADING' AND upload_strategy IS NULL))
                    """, Map.of("assetId", assetId, "sessionId", sessionId, "ownerId", ownerId));
            if (updated != 1) throw new BusinessException(409, "上传会话完成状态冲突");
            return assetId;
        } catch (DuplicateKeyException exception) {
            throw new BusinessException(409, "存储对象已经登记为媒体资产");
        }
    }

    private CreatedSession replay(NewSession requested, SessionView existing) {
        boolean samePayload = Objects.equals(existing.originalFilename(), requested.originalFilename())
                && existing.mediaKind() == requested.mediaKind()
                && Objects.equals(existing.expectedMimeType(), requested.expectedMimeType())
                && existing.expectedSize() == requested.expectedSize()
                && existing.purpose() == requested.purpose();
        if (!samePayload) throw new BusinessException(409, "Idempotency-Key 已被其他上传请求使用");
        return new CreatedSession(existing, true);
    }

    private SessionView requireOwned(UUID sessionId, long ownerId, boolean forUpdate) {
        if (sessionId == null || ownerId <= 0) throw new BusinessException(404, "上传会话不存在");
        String lockClause = forUpdate ? " FOR UPDATE" : "";
        return jdbc.query("""
                SELECT
                """ + SESSION_COLUMNS + """
                FROM content.media_upload_session
                WHERE session_id = :sessionId AND owner_id = :ownerId
                """ + lockClause, ownerSessionParameters(sessionId, ownerId), this::mapSession).stream().findFirst()
                .orElseThrow(() -> new BusinessException(404, "上传会话不存在"));
    }

    private SessionView requireMutableUpload(UUID sessionId, long ownerId, boolean forUpdate) {
        expireSessionIfTimedOut(sessionId, ownerId);
        SessionView session = requireOwned(sessionId, ownerId, forUpdate);
        if (session.status() != MediaUploadStatus.UPLOADING) throw stateConflict(session);
        if (session.uploadStrategy() == null || session.partSize() == null || session.totalParts() == null) {
            throw new BusinessException(409, "上传会话尚未初始化分片布局");
        }
        return session;
    }

    private void validatePart(SessionView session, StoredPart part) {
        if (part.partNumber() > session.totalParts()) throw new BusinessException("上传分片编号超出会话范围");
        long expectedSize = part.partNumber() < session.totalParts()
                ? session.partSize()
                : session.expectedSize() - session.partSize() * (session.totalParts() - 1L);
        if (part.byteSize() != expectedSize) throw new BusinessException("上传分片大小与会话布局不一致");
        if (part.etag() != null && part.etag().length() > 255) throw new BusinessException("上传分片 ETag 过长");
    }

    private void upsertPart(UUID sessionId, StoredPart part) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("sessionId", sessionId)
                .addValue("partNumber", part.partNumber())
                .addValue("byteSize", part.byteSize())
                .addValue("etag", part.etag())
                .addValue("uploadedAt", part.uploadedAt() == null
                        ? null : OffsetDateTime.ofInstant(part.uploadedAt(), ZoneOffset.UTC));
        jdbc.update("""
                INSERT INTO content.media_upload_part (session_id, part_number, byte_size, etag, uploaded_at)
                VALUES (:sessionId, :partNumber, :byteSize, :etag, COALESCE(:uploadedAt, CURRENT_TIMESTAMP))
                ON CONFLICT (session_id, part_number) DO UPDATE
                SET byte_size = EXCLUDED.byte_size, etag = EXCLUDED.etag, uploaded_at = EXCLUDED.uploaded_at
                """, parameters);
    }

    private void touch(UUID sessionId, long ownerId) {
        jdbc.update("""
                UPDATE content.media_upload_session
                SET last_activity_at = CURRENT_TIMESTAMP, version = version + 1
                WHERE session_id = :sessionId AND owner_id = :ownerId AND status = 'UPLOADING'
                """, ownerSessionParameters(sessionId, ownerId));
    }

    private void lockOwner(long ownerId) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(CAST(:lockKey AS text), 0))",
                Map.of("lockKey", "media-upload:" + ownerId), resultSet -> null);
    }

    private int expireTimedOutInternal(long ownerId) {
        return jdbc.update("""
                UPDATE content.media_upload_session
                SET status = 'EXPIRED', last_activity_at = CURRENT_TIMESTAMP, version = version + 1
                WHERE owner_id = :ownerId AND status IN ('CREATED', 'UPLOADING', 'UPLOADED')
                  AND expires_at <= CURRENT_TIMESTAMP
                """, Map.of("ownerId", ownerId));
    }

    private void expireSessionIfTimedOut(UUID sessionId, long ownerId) {
        jdbc.update("""
                UPDATE content.media_upload_session
                SET status = 'EXPIRED', last_activity_at = CURRENT_TIMESTAMP, version = version + 1
                WHERE session_id = :sessionId AND owner_id = :ownerId
                  AND status IN ('CREATED', 'UPLOADING', 'UPLOADED')
                  AND expires_at <= CURRENT_TIMESTAMP
                """, ownerSessionParameters(sessionId, ownerId));
    }

    private SessionView findByIdempotencyKey(long ownerId, UUID idempotencyKey) {
        if (idempotencyKey == null) return null;
        return jdbc.query("""
                SELECT
                """ + SESSION_COLUMNS + """
                FROM content.media_upload_session
                WHERE owner_id = :ownerId AND idempotency_key = :idempotencyKey
                """, Map.of("ownerId", ownerId, "idempotencyKey", idempotencyKey), this::mapSession)
                .stream().findFirst().orElse(null);
    }

    private MapSqlParameterSource sessionParameters(NewSession session) {
        return new MapSqlParameterSource()
                .addValue("sessionId", session.sessionId())
                .addValue("ownerId", session.ownerId())
                .addValue("locationCode", session.storageLocationCode())
                .addValue("bucket", session.bucketName())
                .addValue("storageKey", session.storageKey())
                .addValue("filename", session.originalFilename())
                .addValue("kind", session.mediaKind().name())
                .addValue("mimeType", session.expectedMimeType())
                .addValue("size", session.expectedSize())
                .addValue("expiresAt", OffsetDateTime.ofInstant(session.expiresAt(), ZoneOffset.UTC))
                .addValue("idempotencyKey", session.idempotencyKey())
                .addValue("purpose", session.purpose().name());
    }

    private MapSqlParameterSource ownerSessionParameters(UUID sessionId, long ownerId) {
        return new MapSqlParameterSource().addValue("sessionId", sessionId).addValue("ownerId", ownerId);
    }

    private void validateNewSession(NewSession session, UploadLimits limits) {
        if (session == null || session.sessionId() == null || session.ownerId() <= 0
                || session.mediaKind() == null || session.expiresAt() == null) {
            throw new BusinessException("上传会话参数不完整");
        }
        requiredText(session.storageLocationCode(), 64, "存储位置代码不能为空或过长");
        if (session.bucketName() == null || session.bucketName().length() > 128) {
            throw new BusinessException("存储 bucket 无效或过长");
        }
        requiredText(session.storageKey(), 1024, "存储对象 key 不能为空或过长");
        requiredText(session.originalFilename(), 255, "原始文件名不能为空或过长");
        requiredText(session.expectedMimeType(), 127, "媒体 MIME 类型不能为空或过长");
        if (session.expectedSize() <= 0) throw new BusinessException("媒体大小必须大于 0");
        if (limits == null || limits.maxActiveSessions() <= 0 || limits.maxDailyBytes() <= 0) {
            throw new IllegalArgumentException("upload limits must be positive");
        }
    }

    private static String requiredText(String value, int maxLength, String message) {
        if (value == null || value.isBlank() || value.length() > maxLength) throw new BusinessException(message);
        return value;
    }

    private BusinessException stateConflict(SessionView session) {
        if (session.status() == MediaUploadStatus.EXPIRED) return new BusinessException(410, "上传会话已过期");
        return new BusinessException(409, "上传会话当前状态不允许该操作：" + session.status());
    }

    private SessionView mapSession(ResultSet rs, int rowNumber) throws SQLException {
        String strategy = rs.getString("upload_strategy");
        return new SessionView(
                rs.getObject("session_id", UUID.class), rs.getLong("owner_id"),
                rs.getString("storage_location_code"), rs.getString("bucket_name"), rs.getString("storage_key"),
                rs.getString("original_filename"), MediaKind.valueOf(rs.getString("media_kind")),
                rs.getString("expected_mime_type"), rs.getLong("expected_size"), instant(rs, "expires_at"),
                strategy == null ? null : UploadStrategy.valueOf(strategy), nullableLong(rs, "part_size"),
                nullableInteger(rs, "total_parts"), rs.getString("provider_upload_id"),
                rs.getObject("idempotency_key", UUID.class), instant(rs, "last_activity_at"),
                MediaUploadStatus.valueOf(rs.getString("status")), nullableLong(rs, "asset_id"),
                rs.getString("failure_code"), rs.getString("failure_reason"), nullableInstant(rs, "aborted_at"),
                UploadPurpose.valueOf(rs.getString("purpose"))
        );
    }

    private StoredPart mapPart(ResultSet rs, int rowNumber) throws SQLException {
        return new StoredPart(
                rs.getInt("part_number"), rs.getLong("byte_size"), rs.getString("etag"),
                instant(rs, "uploaded_at"));
    }

    private ClaimedSession toClaimedSession(SessionView session) {
        return new ClaimedSession(
                session.sessionId(), session.ownerId(), session.storageLocationCode(), session.bucketName(),
                session.storageKey(), session.originalFilename(), session.mediaKind(), session.expectedMimeType(),
                session.expectedSize(), session.expiresAt(), session.status(), session.assetId());
    }

    private String metadataJson(StoredMediaObject object) {
        try {
            return objectMapper.writeValueAsString(object.metadata() == null ? Map.of() : object.metadata());
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("无法序列化媒体元数据", exception);
        }
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, OffsetDateTime.class).toInstant();
    }

    private static Instant nullableInstant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static Integer nullableInteger(ResultSet rs, String column) throws SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }
}
