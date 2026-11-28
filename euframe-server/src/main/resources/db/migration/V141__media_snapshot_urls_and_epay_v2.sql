-- Event snapshots use the same canonical media path as the current API.
CREATE FUNCTION pg_temp.canonical_snapshot_media(document text) RETURNS text LANGUAGE sql IMMUTABLE AS $$
    SELECT regexp_replace(document,
        '(^|[^a-zA-Z0-9:/._-])/api/content/media-assets/([1-9][0-9]{0,18})/content',
        '\1/api/v1/media/\2/content', 'g')
$$;
UPDATE message.notification SET payload = pg_temp.canonical_snapshot_media(payload::text)::jsonb
WHERE payload::text LIKE '%/api/content/media-assets/%';
UPDATE message.outbox_event SET payload = pg_temp.canonical_snapshot_media(payload::text)::jsonb
WHERE payload::text LIKE '%/api/content/media-assets/%';
DROP FUNCTION pg_temp.canonical_snapshot_media(text);

-- Select the merchant's actual channels after installing the V2 RSA keys.
UPDATE system.configuration
SET config_value = ((config_value::jsonb - 'epayKey') ||
    jsonb_build_object('epayAlipayEnabled', false, 'epayWechatEnabled', false))::text
WHERE config_key = 'mall_payment';
