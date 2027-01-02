package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.out.MediaUploadSessionPort;
import com.eypasoft.euframe.content.application.port.out.MediaUploadWorkPort;
import com.eypasoft.euframe.content.domain.model.MediaUploadStatus;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 上传完成与清理任务的持久化适配器。
 *
 * <p>终态变更通过 {@code media_upload_cleanup_work} 数据库触发器创建清理任务，
 * 与会话状态同事务提交；应用层负责租约、认领和重试。</p>
 */
@Repository
public class JdbcMediaUploadWorkAdapter implements MediaUploadWorkPort {
    private static final int LEASE_SECONDS = 90;
    private final NamedParameterJdbcTemplate jdbc;
    private final MediaUploadSessionPort sessions;

    public JdbcMediaUploadWorkAdapter(NamedParameterJdbcTemplate jdbc, MediaUploadSessionPort sessions) {
        this.jdbc = jdbc;
        this.sessions = sessions;
    }

    @Override @Transactional
    public Optional<Work> beginCompletion(UUID id, long owner) {
        lockSession(id, owner);
        var session = sessions.get(id, owner);
        if (session.status() == MediaUploadStatus.COMPLETED) return Optional.empty();
        if (session.status() != MediaUploadStatus.COMPLETING && !session.expiresAt().isAfter(java.time.Instant.now()))
            throw new BusinessException(410, "上传会话已过期");
        if (!List.of(MediaUploadStatus.UPLOADING, MediaUploadStatus.UPLOADED, MediaUploadStatus.COMPLETING).contains(session.status())) throw conflict();
        if (liveParts(id)) throw new BusinessException(409, "仍有上传分片正在处理，请稍后完成");
        jdbc.update("INSERT INTO content.media_upload_work(session_id,action) VALUES(:id,'COMPLETE') ON CONFLICT DO NOTHING", Map.of("id", id));
        jdbc.update("UPDATE content.media_upload_session SET status='COMPLETING' WHERE session_id=:id", Map.of("id", id));
        Work claimed = claimOne(id).orElseThrow(() -> new BusinessException(409, "媒体正在处理，请稍后重试"));
        if (claimed.action() != Action.COMPLETE) throw conflict();
        return Optional.of(claimed);
    }

    @Override @Transactional
    public void requestCleanup(UUID id, long owner, boolean abort, String error) {
        lockSession(id, owner);
        var session = sessions.get(id, owner);
        if (session.status() == MediaUploadStatus.COMPLETED) throw new BusinessException(409, "已登记资产不能通过取消上传删除");
        MediaUploadStatus target = abort ? MediaUploadStatus.ABORTED : MediaUploadStatus.FAILED;
        if (session.status() == target) return;
        jdbc.update("""
                UPDATE content.media_upload_session SET status=:status,
                    aborted_at=CASE WHEN :abort THEN COALESCE(aborted_at,CURRENT_TIMESTAMP) ELSE aborted_at END,
                    failure_code=:error, failure_reason=CASE WHEN :abort THEN NULL ELSE '媒体处理失败' END, version=version+1
                WHERE session_id=:id
                """, Map.of("id", id, "status", target.name(), "abort", abort, "error", error));
    }

    @Override @Transactional
    public PartLease beginPart(UUID id, long owner, String key) {
        lockSession(id, owner);
        var session = sessions.get(id, owner);
        if (session.status() == MediaUploadStatus.EXPIRED || (session.status() == MediaUploadStatus.UPLOADING
                && !session.expiresAt().isAfter(java.time.Instant.now()))) throw new BusinessException(410, "上传会话已过期");
        if (session.status() != MediaUploadStatus.UPLOADING) throw conflict();
        UUID token = UUID.randomUUID();
        int count = jdbc.update("""
                INSERT INTO content.media_upload_part_lease(session_id,operation_key,token,lease_until)
                VALUES(:id,:key,:token,CURRENT_TIMESTAMP + make_interval(secs => :lease))
                ON CONFLICT(session_id,operation_key) DO UPDATE SET token=EXCLUDED.token,lease_until=EXCLUDED.lease_until
                WHERE content.media_upload_part_lease.lease_until<CURRENT_TIMESTAMP
                """, Map.of("id", id, "key", key, "token", token, "lease", LEASE_SECONDS));
        if (count != 1) throw new BusinessException(409, "该分片正在处理");
        return new PartLease(id, owner, key, token);
    }

    @Override @Transactional
    public void endPart(PartLease lease) {
        jdbc.update("DELETE FROM content.media_upload_part_lease WHERE session_id=:id AND operation_key=:key AND token=:token",
                Map.of("id", lease.sessionId(), "key", lease.operationKey(), "token", lease.token()));
    }

    @Override @Transactional
    public void recordPart(PartLease lease, com.eypasoft.euframe.objectstorage.StoredPart part) {
        requirePartLease(lease);
        sessions.recordPart(lease.sessionId(), lease.ownerId(), part);
    }

    @Override @Transactional
    public void replaceParts(PartLease lease, List<com.eypasoft.euframe.objectstorage.StoredPart> parts) {
        requirePartLease(lease);
        sessions.replaceParts(lease.sessionId(), lease.ownerId(), parts);
    }

    private void requirePartLease(PartLease lease) {
        lockSession(lease.sessionId(), lease.ownerId());
        if (jdbc.queryForList("""
                SELECT session_id FROM content.media_upload_part_lease
                WHERE session_id=:id AND operation_key=:key AND token=:token AND lease_until>CURRENT_TIMESTAMP
                FOR UPDATE
                """, Map.of("id", lease.sessionId(), "key", lease.operationKey(), "token", lease.token()), UUID.class).isEmpty()) {
            throw conflict();
        }
    }

    @Override @Transactional
    public boolean renewPart(PartLease lease, Duration duration) {
        return jdbc.update("""
                UPDATE content.media_upload_part_lease p SET lease_until=CURRENT_TIMESTAMP + make_interval(secs => :seconds)
                WHERE p.session_id=:id AND operation_key=:key AND token=:token AND lease_until>CURRENT_TIMESTAMP
                  AND EXISTS(SELECT 1 FROM content.media_upload_session s WHERE s.session_id=p.session_id AND s.status='UPLOADING')
                """, Map.of("id", lease.sessionId(), "key", lease.operationKey(), "token", lease.token(), "seconds", duration.toSeconds())) == 1;
    }

    @Override @Transactional
    public boolean renewWork(Work work, Duration duration) {
        return jdbc.update("""
                UPDATE content.media_upload_work SET lease_until=CURRENT_TIMESTAMP + make_interval(secs => :seconds)
                WHERE session_id=:id AND token=:token AND lease_until>CURRENT_TIMESTAMP
                """, Map.of("id", work.sessionId(), "token", work.token(), "seconds", duration.toSeconds())) == 1;
    }

    @Override @Transactional
    public void rememberObject(Work work, String objectId) {
        var params = new org.springframework.jdbc.core.namedparam.MapSqlParameterSource("id", work.sessionId())
                .addValue("token", work.token()).addValue("object", objectId, java.sql.Types.VARCHAR);
        int remembered = jdbc.update("UPDATE content.media_upload_work SET provider_object_id=:object "
                + "WHERE session_id=:id AND token=:token AND lease_until>CURRENT_TIMESTAMP", params);
        if (remembered != 1) throw conflict();
    }

    @Override @Transactional
    public long registerAsset(Work work, MediaUploadSessionPort.StoredMediaObject object) {
        lockSession(work.sessionId(), work.ownerId());
        requireLease(work);
        long asset = sessions.complete(work.sessionId(), work.ownerId(), object);
        jdbc.update("UPDATE content.media_upload_work SET action='CONFIRM',token=NULL,lease_until=NULL,"
                + "available_at=CURRENT_TIMESTAMP,attempts=0,last_error=NULL WHERE session_id=:id", Map.of("id", work.sessionId()));
        return asset;
    }

    @Override @Transactional
    public void reject(Work work, String error) {
        lockSession(work.sessionId(), work.ownerId());
        requireLease(work);
        requestCleanup(work.sessionId(), work.ownerId(), false, error);
    }

    @Override @Transactional
    public void resumeUploading(Work work) {
        lockSession(work.sessionId(), work.ownerId());
        requireLease(work);
        jdbc.update("UPDATE content.media_upload_session SET status='UPLOADING' WHERE session_id=:id AND status='COMPLETING'", Map.of("id", work.sessionId()));
        finish(work);
    }

    @Override @Transactional
    public void finish(Work work) {
        var parameters = Map.of("id", work.sessionId(), "token", work.token());
        // An accepted remote operation can outlive a failed executor. Keep a bounded
        // verification horizon; a single empty HEAD does not prove final absence.
        if (jdbc.update("""
                UPDATE content.media_upload_work SET token=NULL,lease_until=NULL,last_error=NULL,
                    available_at=CURRENT_TIMESTAMP + interval '15 minutes',updated_at=CURRENT_TIMESTAMP
                WHERE session_id=:id AND token=:token AND lease_until>CURRENT_TIMESTAMP
                    AND action='CLEANUP' AND cleanup_until>CURRENT_TIMESTAMP
                """, parameters) == 0) {
            jdbc.update("DELETE FROM content.media_upload_work WHERE session_id=:id AND token=:token AND lease_until>CURRENT_TIMESTAMP", parameters);
        }
    }

    @Override @Transactional
    public void retry(Work work, String error) {
        jdbc.update("""
                UPDATE content.media_upload_work SET token=NULL,lease_until=NULL,last_error=:error,
                    available_at=CURRENT_TIMESTAMP + make_interval(secs => LEAST(300,2*attempts*attempts)),updated_at=CURRENT_TIMESTAMP
                WHERE session_id=:id AND token=:token
                """, Map.of("id", work.sessionId(), "token", work.token(), "error", error));
    }

    @Override @Transactional
    public List<Work> claim(int limit) {
        return jdbc.query("""
                WITH picked AS (
                    SELECT w.session_id FROM content.media_upload_work w
                    WHERE available_at<=CURRENT_TIMESTAMP AND (token IS NULL OR lease_until<CURRENT_TIMESTAMP)
                      AND NOT EXISTS(SELECT 1 FROM content.media_upload_part_lease p WHERE p.session_id=w.session_id AND p.lease_until>CURRENT_TIMESTAMP)
                    ORDER BY available_at,w.session_id LIMIT :limit FOR UPDATE OF w SKIP LOCKED
                )
                UPDATE content.media_upload_work w SET token=gen_random_uuid(),
                    lease_until=CURRENT_TIMESTAMP + make_interval(secs => :lease),
                    attempts=LEAST(attempts+1,10000),updated_at=CURRENT_TIMESTAMP
                FROM picked, content.media_upload_session s
                WHERE w.session_id=picked.session_id AND s.session_id=w.session_id
                    AND (w.token IS NULL OR w.lease_until<CURRENT_TIMESTAMP)
                RETURNING w.session_id,s.owner_id,w.action,w.token,w.provider_object_id
                """, Map.of("limit", Math.clamp(limit, 1, 10), "lease", LEASE_SECONDS), JdbcMediaUploadWorkAdapter::toWork);
    }

    @Override @Transactional
    public int enqueueExpired(int limit) {
        var ids = jdbc.queryForList("""
                SELECT session_id FROM content.media_upload_session WHERE status IN ('CREATED','UPLOADING','UPLOADED')
                    AND expires_at<CURRENT_TIMESTAMP ORDER BY expires_at,session_id LIMIT :limit FOR UPDATE SKIP LOCKED
                """, Map.of("limit", Math.clamp(limit, 1, 100)), UUID.class);
        if (ids.isEmpty()) return 0;
        jdbc.update("UPDATE content.media_upload_session SET status='EXPIRED',version=version+1 WHERE session_id IN (:ids)",
                Map.of("ids", ids));
        jdbc.update("DELETE FROM content.media_upload_part_lease WHERE lease_until<CURRENT_TIMESTAMP AND session_id IN (:ids)",
                Map.of("ids", ids));
        return ids.size();
    }

    private Optional<Work> claimOne(UUID id) {
        UUID token = UUID.randomUUID();
        return jdbc.query("""
                UPDATE content.media_upload_work w SET token=:token,lease_until=CURRENT_TIMESTAMP + make_interval(secs => :lease),
                    attempts=LEAST(attempts+1,10000),updated_at=CURRENT_TIMESTAMP
                FROM content.media_upload_session s WHERE w.session_id=:id AND s.session_id=w.session_id
                    AND (w.token IS NULL OR w.lease_until<CURRENT_TIMESTAMP)
                RETURNING w.session_id,s.owner_id,w.action,w.token,w.provider_object_id
                """, Map.of("id", id, "token", token, "lease", LEASE_SECONDS), JdbcMediaUploadWorkAdapter::toWork).stream().findFirst();
    }

    private static Work toWork(ResultSet row, int index) throws SQLException {
        return new Work(row.getObject(1, UUID.class), row.getLong(2),
                Action.valueOf(row.getString(3)), row.getObject(4, UUID.class), row.getString(5));
    }
    private void lockSession(UUID id, long owner) {
        if (jdbc.queryForList("SELECT session_id FROM content.media_upload_session WHERE session_id=:id AND owner_id=:owner FOR UPDATE",
                Map.of("id", id, "owner", owner), UUID.class).isEmpty())
            throw new BusinessException(404, "上传会话不存在");
    }
    private boolean liveParts(UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM content.media_upload_part_lease WHERE session_id=:id AND lease_until>CURRENT_TIMESTAMP)",
                Map.of("id", id), Boolean.class));
    }
    private void requireLease(Work work) {
        boolean leaseLost = jdbc.queryForList("SELECT session_id FROM content.media_upload_work "
                        + "WHERE session_id=:id AND token=:token AND lease_until>CURRENT_TIMESTAMP FOR UPDATE",
                Map.of("id", work.sessionId(), "token", work.token()), UUID.class).isEmpty();
        if (leaseLost) throw conflict();
    }
    private static BusinessException conflict() { return new BusinessException(409, "上传状态已变化，请刷新后重试"); }
}
