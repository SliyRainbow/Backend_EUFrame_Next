-- R2 uses the standard S3 adapter for existing objects and new uploads alike.
-- Do not seed an installation-specific bucket on a fresh CMS installation.
-- Existing encrypted credentials are retained: operators can complete the S3
-- connection in the admin console without changing asset IDs or object keys.
DELETE FROM system.storage_location l
WHERE l.provider_kind = 'r2-binding'
  AND NOT l.default_upload
  AND COALESCE(l.encrypted_secrets, '') = ''
  AND NOT EXISTS (SELECT 1 FROM content.media_asset a WHERE a.storage_location_code = l.location_code)
  AND NOT EXISTS (SELECT 1 FROM content.media_upload_session s WHERE s.storage_location_code = l.location_code);

UPDATE system.storage_location
SET provider_kind = 's3',
    display_name = CASE WHEN display_name = '旧站上传（R2，经媒体网关）' THEN 'R2 对象存储' ELSE display_name END,
    settings_json = (jsonb_build_object('region', 'auto') || settings_json::jsonb)::text,
    updated_at = CURRENT_TIMESTAMP
WHERE provider_kind = 'r2-binding';
