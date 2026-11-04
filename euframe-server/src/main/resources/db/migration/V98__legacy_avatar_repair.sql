-- V98: 旧站用户的头像修复（第二轮共 43 个坏头像）。
--
-- 背景：老站七牛 → R2 的迁移是 1:1 全量搬的（老站自己的 artifacts/r2-migration-audit/REPORT.md：
-- uploads/ 19048 个对象全部存在、大小一致），所以「桶里没有」= 老站历史上删过这个文件。
-- 43 个头像指向的对象在桶里不存在，分两种：
--
-- 1. 5 个：用户在老站换过头像，EUFrame 库里还是导入时的旧值。老站当前用的对象在桶里，登记成资产并改指向。
-- 2. 38 个：老站自己的页面上也是 404（实机验过 author/121、/148、/398），文件确实早就丢了，
--    没有可恢复的来源。头像置空，前端与接口对空头像都有默认样式（ProfileHero / UserMenu 的 v-if 分支），
--    比留一个取不到的对象键好——留着的症状是空白头像加每次访问都白跑一次网关。
--
-- 资产行本身保留（作品、论坛、商城、评论里可能还引用着，删了会丢引用关系），只改 user_account 的指向。
-- 横幅（10 个）与已发布作品里的素材（10 个）不在本次范围；后者要先确认还有没有备份。
--
-- 认人的依据是老站导出（db-export/2026-08-29/old_wp_26_10_14.sql）里 zib_other_data 的 custom_avatar，
-- 按用户名对上（EUFrame 的 external_account 只有 QQ，老站用户号没有全量保留）。

-- 挂新资产：位置、桶、大小与类型照对象本身填；摘要未知，与历次旧站导入一样写占位
CREATE FUNCTION pg_temp.register_legacy_avatar(new_owner bigint, new_key text, new_size bigint, new_mime text)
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
    -- 头像要能被作者改（正文里的站内图必须属于作者），归属统一给引用它的用户
    UPDATE content.media_asset SET owner_id = new_owner, updated_at = CURRENT_TIMESTAMP, version = version + 1
    WHERE id = created AND owner_id <> new_owner;
    RETURN created;
END $$;

-- 老站已经换过头像的 5 个：登记新对象并把引用改过去
DO $$
DECLARE
    entry record;
    target_user bigint;
    new_asset bigint;
BEGIN
    FOR entry IN
        SELECT * FROM (VALUES
            ('LUMO_Xu', 'uploads/2026/08/20260816035426102-彩彩摸鱼头_猫猫嘴版.jpg', 491402, 'image/jpeg'),
            ('VesperXinHai', 'uploads/2026/08/20260827234656805-欣海头像（透明）.jpg', 88240, 'image/jpeg'),
            ('SilentMirth', 'uploads/2026/08/20260802103150424-微信图片_20260802102925_76_2.png', 3100018, 'image/png'),
            ('tiantang', 'uploads/2026/07/20260731195327177-9BAB239A6044B4AB7E1578AA4685E44E.jpg', 129660, 'image/jpeg'),
            ('苏晨', 'uploads/2026/08/20260801153137279-t013882cc1c351b54aa.png', 15858, 'image/png')
        ) AS t(username, new_key, byte_size, mime_type)
    LOOP
        SELECT id INTO target_user FROM identity.user_account WHERE username = entry.username;
        CONTINUE WHEN target_user IS NULL;
        new_asset := pg_temp.register_legacy_avatar(target_user, entry.new_key, entry.byte_size, entry.mime_type);
        UPDATE identity.user_account
        SET avatar = '/api/content/media-assets/' || new_asset || '/content',
            updated_at = CURRENT_TIMESTAMP,
            version = version + 1
        WHERE id = target_user;
    END LOOP;
END $$;

-- 老站自己也取不到的 38 个：清空头像，走默认样式。
-- 头像列里还有 QQ 头像等站外地址（不是媒体资产地址），转换资产 id 前先按格式挡掉，别让它们参与类型转换。
CREATE FUNCTION pg_temp.referenced_avatar_asset(old_locator text) RETURNS bigint LANGUAGE sql STABLE AS $$
    SELECT id FROM content.media_asset
    WHERE storage_location_code = 'r2-legacy' AND storage_key = replace(old_locator, 'https://cdn.eqmemory.cn/', '')
$$;

UPDATE identity.user_account
SET avatar = NULL, updated_at = CURRENT_TIMESTAMP, version = version + 1
WHERE avatar ~ '^/api/content/media-assets/[0-9]+/content$'
  AND avatar IN (
    SELECT '/api/content/media-assets/' || pg_temp.referenced_avatar_asset(locator) || '/content'
    FROM (VALUES
        ('https://cdn.eqmemory.cn/uploads/2023/10/20231021075839399-6f19fa539e910967-150x150.jpg'),
        ('https://cdn.eqmemory.cn/uploads/2023/10/20231021080830644-qxlarge-dsc-49961CDA9E7EA9DDBDF9F64095C95D3B-150x150.jpg'),
        ('https://cdn.eqmemory.cn/uploads/2023/10/20231021082139600-1000059812-150x150.jpg'),
        ('https://cdn.eqmemory.cn/uploads/2023/10/20231021082236813-Image_1697256597396-150x150.jpg'),
        ('https://cdn.eqmemory.cn/uploads/2023/10/20231021082837931-39FC3C3C-B441-4857-985C-1C4FA35E56F5-150x150.png'),
        ('https://cdn.eqmemory.cn/uploads/2023/10/20231021084947211-A4814A66-36AE-482E-B4C1-290D5D332F93-150x150.png'),
        ('https://cdn.eqmemory.cn/uploads/2023/10/20231021090634875-@YW0GL_BY1Y29YWP1@RW_tmb-150x150.jpg'),
        ('https://cdn.eqmemory.cn/uploads/2023/10/20231021090947196-7009177d3d5787f3a0b26c1331dfc9e739ce4959_raw-150x150.jpg'),
        ('https://cdn.eqmemory.cn/uploads/2023/10/20231021093305410-1670984226989-150x150.jpeg'),
        ('https://cdn.eqmemory.cn/uploads/2023/10/20231021093502453-5C736B23E9052B31C244CAFCBCCC8CCF-150x150.jpg'),
        ('https://cdn.eqmemory.cn/uploads/2023/10/20231021093656540-Screenshot_20231020_215249-150x150.jpg'),
        ('https://cdn.eqmemory.cn/uploads/2023/10/20231021094422943-u16972112541222066318fm253app138fJPEG-150x150.jpg'),
        ('https://cdn.eqmemory.cn/uploads/2023/10/20231021100058498-无标题290_20230930114825-150x150.png'),
        ('https://cdn.eqmemory.cn/uploads/2023/10/20231021100914368-aaa1-150x150.jpg'),
        ('https://cdn.eqmemory.cn/uploads/2023/10/20231022063731997-retouch_2023100122231473-150x150.jpg'),
        ('https://cdn.eqmemory.cn/uploads/2023/10/20231022080351852-42aefc90b655bf32f2fd6ec61ab9f7402d805d16_raw-150x150.jpg'),
        ('https://cdn.eqmemory.cn/uploads/2023/10/20231022081040883-41b78181f11e7a85f3f6ff0454e10467-150x150.png'),
        ('https://cdn.eqmemory.cn/uploads/2023/10/20231022081841477-头像-150x150.jpg'),
        ('https://cdn.eqmemory.cn/uploads/2023/10/20231024044701165-无标题75_20231009150822-150x150.png'),
        ('https://cdn.eqmemory.cn/uploads/2023/10/20231024080440397-thumbImage_1696694054188-150x150.jpg'),
        ('https://cdn.eqmemory.cn/uploads/2023/10/20231024090450133-20231023085523444-150x150.jpg'),
        ('https://cdn.eqmemory.cn/uploads/2024/02/20240228102934860-Screenshot_20240222_092350-150x150.jpg'),
        ('https://cdn.eqmemory.cn/uploads/2024/04/20240414001123480-lofter_1713014376225-150x150.jpg'),
        ('https://cdn.eqmemory.cn/uploads/2024/05/20240528204648924-images-150x150.jpg'),
        ('https://cdn.eqmemory.cn/uploads/2024/05/20240531101227734-79A248307118AD54A24AD6D40127A751-150x150.png'),
        ('https://cdn.eqmemory.cn/uploads/2024/05/20240531124356646-IMG_2024_01_31_20_11_05_585-150x150.jpg'),
        ('https://cdn.eqmemory.cn/uploads/2024/06/20240601023541221-Screenshot_2024_0203_054912-150x150.png'),
        ('https://cdn.eqmemory.cn/uploads/2024/06/20240607005609743-fgw461-150x150.jpg'),
        ('https://cdn.eqmemory.cn/uploads/2024/06/20240610213450683-Image_1701512155196-150x150.png'),
        ('https://cdn.eqmemory.cn/uploads/2024/06/20240629000822159-1718608269489cda8564426bd75f6481caca471b8305e6afdbf1a-150x150.jpg'),
        ('https://cdn.eqmemory.cn/uploads/2024/06/20240630001717995-77e6afa95afa28d965a4d0d6b8c2ed2cc9297e2e_raw-150x150.jpg'),
        ('https://cdn.eqmemory.cn/uploads/2024/08/20240822001547761-3363112__safe_artist-colon-pabbley_derpyhooves_pegasus_pony_g4_3p_bipedal_blushlines_blushing_chestfluff_choker_clothes_cute_derpabetes_female_grayscale_hear-150x150.jpg'),
        ('https://cdn.eqmemory.cn/uploads/2024/08/20240830193652962-IMG_20240815_222532-150x150.jpg'),
        ('https://cdn.eqmemory.cn/uploads/2025/01/20250121184211209-IMG_0184.jpeg'),
        ('https://cdn.eqmemory.cn/uploads/2025/10/20251005173346344-1757861649381ee34969d58bfdb9a5e4d0c9d441f52e8f77a37c2.jpg'),
        ('https://cdn.eqmemory.cn/uploads/2026/02/20260214125534106-Image_1764220652760-scaled.jpg'),
        ('https://cdn.eqmemory.cn/uploads/2026/02/20260223073221529-35545.jpg'),
        ('https://cdn.eqmemory.cn/uploads/2026/06/20260603141950813-封面.jpg')
    ) AS t(locator)
);
