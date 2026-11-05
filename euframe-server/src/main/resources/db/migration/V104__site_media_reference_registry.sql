-- URL-backed site images need the same deletion protection as typed article media.
-- This projection stores identities only. Source fields remain authoritative, and source
-- triggers remove old references transactionally when an avatar, theme or post changes.
CREATE TABLE content.site_media_reference (
    source_kind varchar(128) NOT NULL,
    source_id varchar(255) NOT NULL,
    asset_id bigint NOT NULL REFERENCES content.media_asset(id) ON DELETE RESTRICT,
    PRIMARY KEY (source_kind, source_id, asset_id)
);
CREATE INDEX idx_site_media_reference_asset ON content.site_media_reference(asset_id);
CREATE TRIGGER trg_site_media_live_asset BEFORE INSERT OR UPDATE OF asset_id ON content.site_media_reference
    FOR EACH ROW EXECUTE FUNCTION content.guard_live_media_reference();

CREATE FUNCTION content.site_media_asset_ids(document text) RETURNS TABLE(asset_id bigint)
LANGUAGE sql IMMUTABLE AS $$
    SELECT DISTINCT matched[1]::bigint
    FROM regexp_matches(document, '/api/content/media-assets/([1-9][0-9]{0,18})/content', 'g') matched
    WHERE matched[1]::numeric <= 9223372036854775807;
$$;

CREATE FUNCTION content.sync_site_media_reference() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    source_type text := TG_TABLE_SCHEMA || '.' || TG_TABLE_NAME;
    document jsonb;
    selected jsonb := '{}'::jsonb;
    field_index integer;
BEGIN
    IF TG_OP <> 'INSERT' THEN
        DELETE FROM content.site_media_reference
        WHERE source_kind = source_type AND source_id = to_jsonb(OLD) ->> TG_ARGV[0];
    END IF;
    IF TG_OP <> 'DELETE' THEN
        document := to_jsonb(NEW);
        FOR field_index IN 1..TG_NARGS - 1 LOOP
            selected := selected || jsonb_build_object(TG_ARGV[field_index], document -> TG_ARGV[field_index]);
        END LOOP;
        INSERT INTO content.site_media_reference(source_kind, source_id, asset_id)
        SELECT source_type, document ->> TG_ARGV[0], ids.asset_id
        FROM content.site_media_asset_ids(selected::text) ids
        JOIN content.media_asset asset ON asset.id = ids.asset_id ORDER BY ids.asset_id;
    END IF;
    RETURN NULL;
END;
$$;

-- Only the listed image-bearing fields are scanned, never credentials or unrelated columns.
DO $$
DECLARE
    source record;
    columns_sql text;
    args_sql text;
    json_sql text;
BEGIN
    FOR source IN SELECT * FROM (VALUES
        ('identity', 'user_account', 'id', ARRAY['avatar','banner']),
        ('forum', 'topic', 'id', ARRAY['content_html','cover_image','preview_images']),
        ('forum', 'reply', 'id', ARRAY['content_html']),
        ('forum', 'board', 'id', ARRAY['icon']),
        ('interaction', 'comment', 'id', ARRAY['content_html']),
        ('commerce', 'merchant', 'id', ARRAY['logo_url']),
        ('commerce', 'merchant_application', 'id', ARRAY['extra_fields']),
        ('commerce', 'product', 'id', ARRAY['cover_url','description']),
        ('commerce', 'product_sku', 'id', ARRAY['image_url']),
        ('commerce', 'product_image', 'id', ARRAY['image_url']),
        ('commerce', 'product_evaluation_image', 'id', ARRAY['image_url']),
        ('decoration', 'catalog_item', 'id', ARRAY['image_url']),
        ('theme', 'user_theme', 'user_id', ARRAY['settings']),
        ('system', 'configuration', 'config_key', ARRAY['config_value'])
    ) AS sources(schema_name, table_name, key_name, fields) LOOP
        SELECT string_agg(format('%I', name), ', '), string_agg(format('%L', name), ', '),
               string_agg(format('%L, source.%I', name, name), ', ')
        INTO columns_sql, args_sql, json_sql FROM unnest(source.fields) name;
        EXECUTE format('CREATE TRIGGER trg_site_media_reference AFTER INSERT OR DELETE OR UPDATE OF %s ON %I.%I '
            'FOR EACH ROW EXECUTE FUNCTION content.sync_site_media_reference(%L, %s)',
            columns_sql, source.schema_name, source.table_name, source.key_name, args_sql);
        EXECUTE format('INSERT INTO content.site_media_reference(source_kind, source_id, asset_id) '
            'SELECT %L, source.%I::text, ids.asset_id FROM %I.%I source, '
            'LATERAL content.site_media_asset_ids(jsonb_build_object(%s)::text) ids '
            'JOIN content.media_asset asset ON asset.id = ids.asset_id ORDER BY ids.asset_id',
            source.schema_name || '.' || source.table_name, source.key_name, source.schema_name, source.table_name, json_sql);
    END LOOP;
END;
$$;

-- Publicly readable is an access policy, not a reference. Unused public uploads can now
-- be removed while referenced private theme images and all published site images remain safe.
CREATE OR REPLACE FUNCTION content.guard_media_asset_deletion() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.status = 'DELETED' AND OLD.status <> 'DELETED' AND (
        EXISTS (SELECT 1 FROM content.article_media WHERE asset_id = OLD.id)
        OR EXISTS (SELECT 1 FROM content.article_revision_media WHERE asset_id = OLD.id)
        OR EXISTS (SELECT 1 FROM content.site_media_reference WHERE asset_id = OLD.id)
    ) THEN
        RAISE EXCEPTION 'Referenced files cannot be deleted' USING ERRCODE = '23514', CONSTRAINT = 'ck_media_asset_not_in_use';
    END IF;
    RETURN NEW;
END;
$$;
