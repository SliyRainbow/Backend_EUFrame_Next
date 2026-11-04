ALTER TABLE content.media_upload_session DROP CONSTRAINT ck_media_upload_status;
ALTER TABLE content.media_upload_session ADD CONSTRAINT ck_media_upload_status
    CHECK (status IN ('CREATED','UPLOADING','UPLOADED','COMPLETING','COMPLETED','EXPIRED','FAILED','ABORTED'));

CREATE TABLE content.media_upload_work (
    session_id uuid PRIMARY KEY REFERENCES content.media_upload_session(session_id) ON DELETE CASCADE,
    action varchar(16) NOT NULL CHECK (action IN ('COMPLETE','CLEANUP','CONFIRM')),
    provider_object_id varchar(255),
    token uuid,
    lease_until timestamptz,
    available_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    cleanup_until timestamptz,
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    last_error varchar(64),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_media_work_lease CHECK ((token IS NULL) = (lease_until IS NULL))
);
CREATE INDEX idx_media_upload_work_ready ON content.media_upload_work(available_at, session_id);

CREATE TABLE content.media_upload_part_lease (
    session_id uuid NOT NULL REFERENCES content.media_upload_session(session_id) ON DELETE CASCADE,
    operation_key varchar(32) NOT NULL,
    token uuid NOT NULL,
    lease_until timestamptz NOT NULL,
    PRIMARY KEY(session_id, operation_key)
);
CREATE INDEX idx_media_part_lease_expiry ON content.media_upload_part_lease(lease_until);

-- Terminal sessions may have failed remote cleanup before this migration.
INSERT INTO content.media_upload_work(session_id, action, provider_object_id, cleanup_until)
SELECT s.session_id, CASE WHEN s.status='COMPLETED' THEN 'CONFIRM' ELSE 'CLEANUP' END, a.provider_object_id,
       CASE WHEN s.status<>'COMPLETED' THEN CURRENT_TIMESTAMP + interval '1 day' END
FROM content.media_upload_session s LEFT JOIN content.media_asset a ON a.id=s.asset_id
WHERE s.status IN ('FAILED','ABORTED','EXPIRED','COMPLETED');

COMMENT ON TABLE content.media_upload_work IS 'Durable media completion and compensation. Token fences stale executors; retry state survives process failure.';
COMMENT ON TABLE content.media_upload_part_lease IS 'Active proxy operations; session row lock coordinates parallel parts with completion/cancellation.';

CREATE FUNCTION content.enqueue_media_upload_cleanup() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.status IN ('FAILED','EXPIRED','ABORTED') AND OLD.status IS DISTINCT FROM NEW.status THEN
        INSERT INTO content.media_upload_work(session_id,action,available_at,cleanup_until)
        VALUES(NEW.session_id,'CLEANUP',CURRENT_TIMESTAMP + interval '3 minutes',CURRENT_TIMESTAMP + interval '1 day')
        ON CONFLICT(session_id) DO UPDATE SET action='CLEANUP',token=NULL,lease_until=NULL,
            cleanup_until=CURRENT_TIMESTAMP + interval '1 day',
            available_at=GREATEST(CURRENT_TIMESTAMP + interval '3 minutes',COALESCE(content.media_upload_work.lease_until,CURRENT_TIMESTAMP)),
            updated_at=CURRENT_TIMESTAMP;
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER media_upload_cleanup_work AFTER UPDATE OF status ON content.media_upload_session
    FOR EACH ROW EXECUTE FUNCTION content.enqueue_media_upload_cleanup();
