-- Pending revisions are not public media references. Track them separately so deleting an
-- unused upload cannot destroy a saved revision or accidentally make its media public.
CREATE TABLE content.article_revision_media (
    article_id bigint NOT NULL REFERENCES content.article_revision(article_id) ON DELETE CASCADE,
    asset_id bigint NOT NULL REFERENCES content.media_asset(id) ON DELETE RESTRICT,
    PRIMARY KEY (article_id, asset_id)
);
CREATE INDEX idx_article_revision_media_asset ON content.article_revision_media(asset_id);

CREATE FUNCTION content.revision_media_asset_ids(document jsonb) RETURNS TABLE(asset_id bigint)
LANGUAGE sql IMMUTABLE AS $$
    WITH RECURSIVE fields(name, value) AS (
        SELECT NULL::text, document
        UNION ALL
        SELECT child.key, child.value FROM fields
        CROSS JOIN LATERAL (
            SELECT key, value FROM jsonb_each(CASE WHEN jsonb_typeof(fields.value) = 'object' THEN fields.value ELSE '{}'::jsonb END)
            UNION ALL
            SELECT NULL::text, value FROM jsonb_array_elements(CASE WHEN jsonb_typeof(fields.value) = 'array' THEN fields.value ELSE '[]'::jsonb END)
        ) child
    ), tokens(token) AS (
        SELECT value #>> '{}' FROM fields WHERE name ~ '[Aa]ssetId$'
        UNION
        SELECT match[1] FROM fields,
            LATERAL regexp_matches(value #>> '{}', '/api/content/media-assets/([1-9][0-9]{0,18})/', 'g') match
        WHERE name = 'bodyHtml'
    )
    SELECT DISTINCT token::bigint FROM tokens
    WHERE token ~ '^[1-9][0-9]{0,18}$' AND token::numeric <= 9223372036854775807;
$$;

CREATE FUNCTION content.sync_revision_media() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    DELETE FROM content.article_revision_media WHERE article_id = NEW.article_id;
    INSERT INTO content.article_revision_media(article_id, asset_id)
        SELECT NEW.article_id, asset_id FROM content.revision_media_asset_ids(NEW.content) ORDER BY asset_id;
    RETURN NULL;
END;
$$;
CREATE TRIGGER trg_sync_revision_media AFTER INSERT OR UPDATE OF content ON content.article_revision
    FOR EACH ROW EXECUTE FUNCTION content.sync_revision_media();

INSERT INTO content.article_revision_media(article_id, asset_id)
    SELECT revision.article_id, ids.asset_id FROM content.article_revision revision,
    LATERAL content.revision_media_asset_ids(revision.content) ids;

-- A shared row lock serializes new references with deletion of the same asset.
CREATE FUNCTION content.guard_live_media_reference() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE asset_status text;
BEGIN
    SELECT status INTO asset_status FROM content.media_asset WHERE id = NEW.asset_id FOR SHARE;
    IF asset_status = 'DELETED' THEN
        RAISE EXCEPTION 'A deleted file cannot be referenced' USING ERRCODE = '23514', CONSTRAINT = 'ck_media_asset_not_deleted';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_article_media_live_asset BEFORE INSERT OR UPDATE OF asset_id ON content.article_media
    FOR EACH ROW EXECUTE FUNCTION content.guard_live_media_reference();
CREATE TRIGGER trg_revision_media_live_asset BEFORE INSERT OR UPDATE OF asset_id ON content.article_revision_media
    FOR EACH ROW EXECUTE FUNCTION content.guard_live_media_reference();

CREATE FUNCTION content.guard_media_asset_deletion() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.status = 'DELETED' AND OLD.status <> 'DELETED' AND (
        OLD.publicly_readable
        OR EXISTS (SELECT 1 FROM content.article_media WHERE asset_id = OLD.id)
        OR EXISTS (SELECT 1 FROM content.article_revision_media WHERE asset_id = OLD.id)
    ) THEN
        RAISE EXCEPTION 'Referenced or public files cannot be deleted' USING ERRCODE = '23514', CONSTRAINT = 'ck_media_asset_not_in_use';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_media_asset_safe_deletion BEFORE UPDATE OF status ON content.media_asset
    FOR EACH ROW EXECUTE FUNCTION content.guard_media_asset_deletion();

-- Committed alongside the tombstone, retried after outages or restarts. Completed entries
-- retain the deletion history without retaining any new copy of the storage credentials.
CREATE TABLE content.media_asset_deletion (
    asset_id bigint PRIMARY KEY REFERENCES content.media_asset(id) ON DELETE CASCADE,
    requested_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    next_attempt_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    completed_at timestamptz
);
CREATE INDEX idx_media_asset_deletion_pending ON content.media_asset_deletion(next_attempt_at, asset_id)
    WHERE completed_at IS NULL;
