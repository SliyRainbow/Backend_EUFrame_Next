-- Retire an unused experimental adapter without leaving dangling media or upload references.
DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM system.storage_location location
        WHERE location.provider_kind = '123pan' AND (
            EXISTS (SELECT 1 FROM content.media_asset asset WHERE asset.storage_location_code = location.location_code)
            OR EXISTS (SELECT 1 FROM content.media_upload_session upload WHERE upload.storage_location_code = location.location_code)
        )
    ) THEN
        RAISE EXCEPTION 'The retired experimental storage adapter still has referenced locations';
    END IF;
END $$;
DELETE FROM system.storage_location WHERE provider_kind = '123pan';

-- Reference extractors and URL constraints must switch in the same transaction as stored documents.
CREATE OR REPLACE FUNCTION content.revision_media_asset_ids(document jsonb) RETURNS TABLE(asset_id bigint)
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
            LATERAL regexp_matches(value #>> '{}', '/api/v1/media/([1-9][0-9]{0,18})/', 'g') match
        WHERE name = 'bodyHtml'
    )
    SELECT DISTINCT token::bigint FROM tokens
    WHERE token ~ '^[1-9][0-9]{0,18}$' AND token::numeric <= 9223372036854775807;
$$;

CREATE OR REPLACE FUNCTION content.site_media_asset_ids(document text) RETURNS TABLE(asset_id bigint)
LANGUAGE sql IMMUTABLE AS $$
    SELECT DISTINCT matched[1]::bigint
    FROM regexp_matches(document, '/api/v1/media/([1-9][0-9]{0,18})/content', 'g') matched
    WHERE matched[1]::numeric <= 9223372036854775807;
$$;


ALTER TABLE commerce.product_evaluation_image DROP CONSTRAINT ck_product_evaluation_image_url;
ALTER TABLE decoration.catalog_item DROP CONSTRAINT ck_catalog_item_image_url;

-- Rewrite only canonical site paths. Object keys, external links, IDs and access policy stay unchanged.
CREATE FUNCTION pg_temp.canonical_media_urls(document text) RETURNS text LANGUAGE sql IMMUTABLE AS $$
    SELECT regexp_replace(document,
        '(^|[^a-zA-Z0-9:/._-])/api/content/media-assets/([1-9][0-9]{0,18})/content',
        '\1/api/v1/media/\2/content', 'g')
$$;

DO $$
DECLARE
    field record;
    sql_type text;
    expression text;
BEGIN
    FOR field IN SELECT * FROM (VALUES
        ('identity', 'user_account', 'avatar'), ('identity', 'user_account', 'banner'),
        ('forum', 'topic', 'content_html'), ('forum', 'topic', 'cover_image'), ('forum', 'topic', 'preview_images'),
        ('forum', 'reply', 'content_html'), ('forum', 'board', 'icon'),
        ('interaction', 'comment', 'content_html'),
        ('commerce', 'merchant', 'logo_url'), ('commerce', 'merchant_application', 'extra_fields'),
        ('commerce', 'product', 'cover_url'), ('commerce', 'product', 'description'),
        ('commerce', 'product_sku', 'image_url'), ('commerce', 'product_image', 'image_url'),
        ('commerce', 'product_evaluation_image', 'image_url'), ('commerce', 'order_line', 'image_url'),
        ('commerce', 'order_line_image_review', 'previous_url'),
        ('decoration', 'catalog_item', 'image_url'), ('theme', 'user_theme', 'settings'),
        ('system', 'configuration', 'config_value'),
        ('content', 'article', 'body_html'), ('content', 'article_revision', 'content'),
        ('content', 'literature_chapter', 'body_html'), ('content', 'document', 'body_html')
    ) AS fields(schema_name, table_name, column_name) LOOP
        SELECT format_type(attr.atttypid, attr.atttypmod) INTO STRICT sql_type
        FROM pg_attribute attr
        WHERE attr.attrelid = format('%I.%I', field.schema_name, field.table_name)::regclass
          AND attr.attname = field.column_name AND NOT attr.attisdropped;
        expression := format('pg_temp.canonical_media_urls(%I::text)::%s', field.column_name, sql_type);
        EXECUTE format('UPDATE %I.%I SET %I = %s WHERE %I::text LIKE %L',
            field.schema_name, field.table_name, field.column_name, expression,
            field.column_name, '%/api/content/media-assets/%');
    END LOOP;
END $$;

ALTER TABLE commerce.product_evaluation_image ADD CONSTRAINT ck_product_evaluation_image_url CHECK (
    image_url ~ '^https://[^[:space:]/@]+/'
    OR image_url ~ '^/api/v1/media/[1-9][0-9]{0,17}/content$'
);
ALTER TABLE decoration.catalog_item ADD CONSTRAINT ck_catalog_item_image_url CHECK (
    image_url IS NULL OR image_url ~ '^https://[^[:space:]/@]+/'
    OR image_url ~ '^/api/v1/media/[1-9][0-9]{0,17}/content$'
);
DROP FUNCTION pg_temp.canonical_media_urls(text);

-- Discard cached DTOs containing the previous file addresses without flushing unrelated Redis data.
UPDATE system.cache_revision SET revision = revision + 1;
