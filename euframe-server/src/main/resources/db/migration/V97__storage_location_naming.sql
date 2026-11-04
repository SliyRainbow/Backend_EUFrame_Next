-- V97: 存储位置与媒体资产的命名、约束整理。
--
-- 1. system.storage_location：
--    - 删掉 V7 建、V10 改用 settings_json / encrypted_secrets 之后就没人读写的 4 列；
--    - 主键、唯一约束和 id 序列还带着 V10 改表名之前的 media_ 前缀，改成与表名一致；
--    - delivery_mode 加 CHECK，只认后端 DeliveryMode 的三种代码（原来只靠代码校验）。
-- 2. content.media_asset / media_upload_session：
--    - storage_provider 存的一直是存储位置代码（local、r2-legacy），不是适配器类型，改名 storage_location_code；
--      长度放宽到与 location_code 相同的 64；
--    - 外链资产的伪位置 LEGACY_REMOTE 改成与位置代码同一写法的 legacy-remote；其余大写的代码（早期写进去的 S3、LOCAL）
--      转成小写，运行时找位置本来就不分大小写，含义不变；两表都加位置代码的格式 CHECK（与 ck_storage_location_code
--      同一规则），转完仍不合规则的列出来报错，不替人猜。
-- 3. bucket_name 不动：旧站导入时同一个文件可能登记了两条资产（一条的 bucket_name 记成 wordpress），
--    唯一键 (storage_location_code, bucket_name, storage_key) 正靠它区分。合并重复登记要改正文、封面等处的引用，另行处理。
--
-- 不新增从资产表到位置表的外键：两张表分属 content 与 system 两个模块，跨模块外键会把两个模块绑在一起，
-- 而且 legacy-remote 不是真实位置。被资产或上传会话用到的位置不能删、不能改存放位置（见 StorageLocationUsage）。

ALTER TABLE system.storage_location
    DROP COLUMN endpoint_origin,
    DROP COLUMN region,
    DROP COLUMN bucket_name,
    DROP COLUMN credential_reference;

ALTER TABLE system.storage_location RENAME CONSTRAINT media_storage_location_pkey TO storage_location_pkey;
ALTER TABLE system.storage_location RENAME CONSTRAINT uk_media_storage_location_code TO uk_storage_location_code;
ALTER SEQUENCE system.media_storage_location_id_seq RENAME TO storage_location_id_seq;

ALTER TABLE system.storage_location
    ADD CONSTRAINT ck_storage_location_delivery_mode
        CHECK (delivery_mode IN ('application-stream', 'provider-presign', 'worker-gateway'));

ALTER TABLE content.media_asset RENAME COLUMN storage_provider TO storage_location_code;
ALTER TABLE content.media_upload_session RENAME COLUMN storage_provider TO storage_location_code;
ALTER TABLE content.media_asset ALTER COLUMN storage_location_code TYPE varchar(64);
ALTER TABLE content.media_upload_session ALTER COLUMN storage_location_code TYPE varchar(64);
ALTER INDEX content.uk_media_asset_provider_object RENAME TO uk_media_asset_location_object;

UPDATE content.media_asset SET storage_location_code = 'legacy-remote' WHERE upper(storage_location_code) = 'LEGACY_REMOTE';
UPDATE content.media_upload_session SET storage_location_code = 'legacy-remote' WHERE upper(storage_location_code) = 'LEGACY_REMOTE';
-- 其余代码一律小写：运行时找位置本来就不分大小写（LOCAL 找的就是 local），含义不变
UPDATE content.media_asset SET storage_location_code = lower(storage_location_code)
WHERE storage_location_code <> lower(storage_location_code);
UPDATE content.media_upload_session SET storage_location_code = lower(storage_location_code)
WHERE storage_location_code <> lower(storage_location_code);

-- 还不合规则的代码（含下划线、空白等）说不清指向哪个位置，不替人猜：列出来，人工改正后再迁
DO $$
DECLARE
    malformed text;
BEGIN
    SELECT string_agg(DISTINCT code, ', ') INTO malformed
    FROM (SELECT storage_location_code AS code FROM content.media_asset
          UNION ALL
          SELECT storage_location_code FROM content.media_upload_session) codes
    WHERE code !~ '^[a-z][a-z0-9-]{1,62}$';
    IF malformed IS NOT NULL THEN
        RAISE EXCEPTION 'V97: storage location codes that match no location rule, fix them first: %', malformed;
    END IF;
END $$;

ALTER TABLE content.media_asset
    ADD CONSTRAINT ck_media_asset_location_code CHECK (storage_location_code ~ '^[a-z][a-z0-9-]{1,62}$');
ALTER TABLE content.media_upload_session
    ADD CONSTRAINT ck_media_upload_location_code CHECK (storage_location_code ~ '^[a-z][a-z0-9-]{1,62}$');

COMMENT ON COLUMN content.media_asset.storage_location_code IS
    '文件所在的存储位置（system.storage_location.location_code）；legacy-remote 不是真实位置，表示旧站留在别的网站上的外链，storage_key 就是那个地址';
COMMENT ON COLUMN content.media_upload_session.storage_location_code IS
    '上传写入的存储位置（system.storage_location.location_code）';
