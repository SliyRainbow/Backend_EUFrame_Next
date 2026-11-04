-- V99: 旧站用户的封面（hero 横幅）修复，与 V98 同一批问题的另一半。
--
-- V98 只处理了头像；用户报「247 的 hero 还显示不出来」时，封面仍是导入时的旧值。做法与 V98 一致：
-- 老站换过封面的登记新对象并改指向，老站自己也取不到的置空走默认底色。
-- 开发库里 238 个封面有 10 个指向桶里不存在的对象，其中只有 LUMO_Xu 一个老站换过（新文件在桶里），
-- 其余 9 个老站自己也取不到（文件早被删）。
--
-- 背景与核对方法见 V98 的注释与 docs/DATABASE_CHANGE_GUIDE.md。

-- 挂新资产：位置、桶、大小与类型照对象本身填；摘要未知，与历次旧站导入一样写占位
CREATE FUNCTION pg_temp.register_legacy_cover(new_owner bigint, new_key text, new_size bigint, new_mime text)
RETURNS bigint LANGUAGE plpgsql AS $$
DECLARE
    created bigint;
BEGIN
    INSERT INTO content.media_asset (owner_id, storage_location_code, bucket_name, storage_key, original_filename,
                                     media_kind, mime_type, byte_size, sha256, status, publicly_readable, metadata)
    VALUES (new_owner, 'r2-legacy', 'eypabucket', new_key, left(regexp_replace(new_key, '^.*/', ''), 255),
            'IMAGE', new_mime, new_size, repeat('0', 64), 'READY', true,
            jsonb_build_object('legacy', true, 'source', 'legacy_reference',
                               'legacyLocator', 'https://cdn.eqmemory.cn/' || new_key,
                               'legacyMigrationStatus', 'VERIFIED_ON_GATEWAY_BUCKET'))
    ON CONFLICT (storage_location_code, bucket_name, storage_key) DO NOTHING;
    SELECT id INTO created FROM content.media_asset
    WHERE storage_location_code = 'r2-legacy' AND bucket_name = 'eypabucket' AND storage_key = new_key;
    UPDATE content.media_asset SET owner_id = new_owner, updated_at = CURRENT_TIMESTAMP, version = version + 1
    WHERE id = created AND owner_id <> new_owner;
    RETURN created;
END $$;

-- 老站换过封面的：登记新对象并把引用改过去
DO $$
DECLARE
    target_user bigint;
    new_asset bigint;
BEGIN
    SELECT id INTO target_user FROM identity.user_account WHERE username = 'LUMO_Xu';
    IF target_user IS NOT NULL THEN
        new_asset := pg_temp.register_legacy_cover(target_user, 'uploads/2026/08/20260816042042708-1.jpg', 299440, 'image/jpeg');
        UPDATE identity.user_account
        SET banner = '/api/content/media-assets/' || new_asset || '/content',
            updated_at = CURRENT_TIMESTAMP,
            version = version + 1
        WHERE id = target_user;
    END IF;
END $$;

-- 老站自己也取不到的 9 个：清空封面，走默认底色
CREATE FUNCTION pg_temp.referenced_cover_asset(old_locator text) RETURNS bigint LANGUAGE sql STABLE AS $$
    SELECT id FROM content.media_asset
    WHERE storage_location_code = 'r2-legacy' AND storage_key = replace(old_locator, 'https://cdn.eqmemory.cn/', '')
$$;

UPDATE identity.user_account
SET banner = NULL, updated_at = CURRENT_TIMESTAMP, version = version + 1
WHERE banner ~ '^/api/content/media-assets/[0-9]+/content$'
  AND banner IN (
    SELECT '/api/content/media-assets/' || pg_temp.referenced_cover_asset(locator) || '/content'
    FROM (VALUES
        ('https://cdn.eqmemory.cn/uploads/2023/10/20231021082212182-Image_1696552344472.jpg'),
        ('https://cdn.eqmemory.cn/uploads/2023/10/20231021094556833-1697639731776.jpg'),
        ('https://cdn.eqmemory.cn/uploads/2023/10/20231022031023907-1689015799255.jpeg'),
        ('https://cdn.eqmemory.cn/uploads/2023/10/20231022063224980-MyLittleBrony.png'),
        ('https://cdn.eqmemory.cn/uploads/2024/04/20240427155828509-Cadence动图5.gif'),
        ('https://cdn.eqmemory.cn/uploads/2024/05/20240501061549594-e1702cf082025aaf0dbee99aecedab64024f1ab2.jpg'),
        ('https://cdn.eqmemory.cn/uploads/2024/06/20240610213420169-Image_1703343504724.png'),
        ('https://cdn.eqmemory.cn/uploads/2024/06/20240630001837292-31bcd5e430f5de97806dc22b7a2e58b54dd4ae37_raw.jpg'),
        ('https://cdn.eqmemory.cn/uploads/2025/07/20250719105937738-Image_144861090819059.jpg')
    ) AS t(locator)
);
