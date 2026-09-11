-- Provider kind describes code; location_code identifies one immutable account/bucket/root.
-- Move the unused draft table into the system-owned schema and turn it into the runtime catalog.
ALTER TABLE content.media_storage_location SET SCHEMA system;
ALTER TABLE system.media_storage_location RENAME TO storage_location;

ALTER TABLE system.storage_location DROP CONSTRAINT IF EXISTS ck_media_storage_location_kind;
ALTER TABLE system.storage_location
    ADD COLUMN display_name character varying(128) NOT NULL DEFAULT '',
    ADD COLUMN enabled boolean NOT NULL DEFAULT true,
    ADD COLUMN default_upload boolean NOT NULL DEFAULT false,
    ADD COLUMN delivery_mode character varying(32) NOT NULL DEFAULT 'application-stream',
    ADD COLUMN delivery_base_url character varying(512) NOT NULL DEFAULT '',
    ADD COLUMN settings_json text NOT NULL DEFAULT '{}',
    ADD COLUMN encrypted_secrets text NOT NULL DEFAULT '',
    ADD COLUMN updated_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ADD CONSTRAINT ck_storage_location_code CHECK (location_code ~ '^[a-z][a-z0-9-]{1,62}$'),
    ADD CONSTRAINT ck_storage_location_settings_json CHECK (settings_json IS JSON OBJECT);

UPDATE system.storage_location
SET display_name = location_code
WHERE display_name = '';

CREATE UNIQUE INDEX uk_storage_location_default_upload
    ON system.storage_location (default_upload) WHERE default_upload;

INSERT INTO system.storage_location (
    location_code, provider_kind, display_name, enabled, default_upload, delivery_mode, settings_json
) VALUES (
    'local', 'local', '本地私有存储', true, true, 'application-stream',
    '{"root":"./uploads/content-private"}'
) ON CONFLICT (location_code) DO NOTHING;

COMMENT ON TABLE system.storage_location IS
    '对象存储位置目录。location_code 是资产持久化标识；provider_kind 由插件工厂解释；敏感配置使用 AES-GCM 密文保存。';
