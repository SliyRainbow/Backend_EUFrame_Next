-- V96: 站内小图并入统一上传管线。
--
-- 头像、横幅、帖子与评论配图、商品评价图、店铺头像、装扮图、主题背景原来走单独的 /api/file/upload：存哪家由
-- 环境变量选（本地磁盘或 123 云盘），把 /api/uploads/... 完整地址写进业务字段，任何人拿到地址就能直接打开。
-- 现在它们和作品素材走同一条分片上传管线（用途 PUBLIC_IMAGE / PRIVATE_IMAGE），存进后台配置的存储位置，
-- 字段里只存站内地址 /api/content/media-assets/{id}/content，由内容端点鉴权交付。
--
-- 1. media_upload_session.purpose：上传用途，决定按哪类规则收、存好的资产谁能看。
-- 2. 已有的 /api/uploads/... 引用（若有）登记成媒体资产：文件留在原处，挂到存储位置 legacy-uploads（本地磁盘，
--    根目录 ./uploads，即原来的上传目录；只在确有引用时创建）。公开处用到的标为公开素材，主题背景只给本人看。
--    123 云盘模式下存的是 123 云盘的 https 直链，属于外站地址，原样保留。
-- 3. 商品评价图、装扮目录图片的地址 CHECK 不再认 /api/uploads/（与 UploadedImageUrls 同口径）。
--
-- 不改资料、帖子、评论与主题的 updated_at：内容没有变，变的只是同一文件的取法。

ALTER TABLE content.media_upload_session
    ADD COLUMN purpose varchar(16) NOT NULL DEFAULT 'WORK',
    ADD CONSTRAINT ck_media_upload_session_purpose CHECK (purpose IN ('WORK', 'PUBLIC_IMAGE', 'PRIVATE_IMAGE'));
COMMENT ON COLUMN content.media_upload_session.purpose IS
    '上传用途：WORK 作品素材；PUBLIC_IMAGE 公开展示的站内小图（存好即公开素材）；PRIVATE_IMAGE 只给本人看的站内小图';

-- 2. 所有写死 /api/uploads/ 地址的引用；owner_id 是引用它的用户，public 表示用在别人也看得到的地方
CREATE TEMPORARY TABLE legacy_upload_ref (
    url      text    NOT NULL,
    owner_id bigint  NOT NULL,
    public   boolean NOT NULL
) ON COMMIT DROP;

INSERT INTO legacy_upload_ref (url, owner_id, public)
SELECT u.avatar, u.id, true FROM identity.user_account u WHERE u.avatar LIKE '/api/uploads/%'
UNION ALL
SELECT u.banner, u.id, true FROM identity.user_account u WHERE u.banner LIKE '/api/uploads/%'
UNION ALL
SELECT t.cover_image, t.author_id, true FROM forum.topic t WHERE t.cover_image LIKE '/api/uploads/%'
UNION ALL
SELECT p.url, t.author_id, true FROM forum.topic t, unnest(t.preview_images) AS p(url)
WHERE p.url LIKE '/api/uploads/%'
UNION ALL
SELECT coalesce(m.match[1], m.match[2]), t.author_id, true
FROM forum.topic t,
     regexp_matches(t.content_html, '"(/api/uploads/[^"<>]+)"|''(/api/uploads/[^''<>]+)''', 'g') AS m(match)
WHERE t.content_html LIKE '%/api/uploads/%'
UNION ALL
SELECT coalesce(m.match[1], m.match[2]), r.author_id, true
FROM forum.reply r,
     regexp_matches(r.content_html, '"(/api/uploads/[^"<>]+)"|''(/api/uploads/[^''<>]+)''', 'g') AS m(match)
WHERE r.content_html LIKE '%/api/uploads/%'
UNION ALL
SELECT coalesce(m.match[1], m.match[2]), c.user_id, true
FROM interaction.comment c,
     regexp_matches(c.content_html, '"(/api/uploads/[^"<>]+)"|''(/api/uploads/[^''<>]+)''', 'g') AS m(match)
WHERE c.content_html LIKE '%/api/uploads/%'
UNION ALL
SELECT i.image_url, e.author_user_id, true
FROM commerce.product_evaluation_image i JOIN commerce.product_evaluation e ON e.id = i.evaluation_id
WHERE i.image_url LIKE '/api/uploads/%'
UNION ALL
SELECT m.logo_url, m.owner_user_id, true FROM commerce.merchant m WHERE m.logo_url LIKE '/api/uploads/%'
UNION ALL
SELECT p.cover_url, m.owner_user_id, true
FROM commerce.product p JOIN commerce.merchant m ON m.id = p.merchant_id
WHERE p.cover_url LIKE '/api/uploads/%'
UNION ALL
SELECT s.image_url, m.owner_user_id, true
FROM commerce.product_sku s JOIN commerce.product p ON p.id = s.product_id JOIN commerce.merchant m ON m.id = p.merchant_id
WHERE s.image_url LIKE '/api/uploads/%'
UNION ALL
SELECT i.image_url, m.owner_user_id, true
FROM commerce.product_image i JOIN commerce.product p ON p.id = i.product_id JOIN commerce.merchant m ON m.id = p.merchant_id
WHERE i.image_url LIKE '/api/uploads/%'
UNION ALL
-- 装扮目录由管理员上传，表里没记是谁：记在最早的管理员名下
SELECT c.image_url,
       coalesce((SELECT min(id) FROM identity.user_account WHERE role = 'ADMIN'),
                (SELECT min(id) FROM identity.user_account WHERE status = 1)),
       true
FROM decoration.catalog_item c WHERE c.image_url LIKE '/api/uploads/%'
UNION ALL
-- 主题只给本人看，用到的图也只给本人看
SELECT m.match[1], th.user_id, false
FROM theme.user_theme th, regexp_matches(th.settings::text, '"(/api/uploads/[^"]+)"', 'g') AS m(match)
WHERE th.settings::text LIKE '%/api/uploads/%';

-- 只认原来的上传口能给出的地址形态（日期目录 + 随机文件名），其余（跳目录之类）原样留着，本来就打不开
CREATE FUNCTION pg_temp.old_upload(url text) RETURNS boolean LANGUAGE sql IMMUTABLE AS $$
    SELECT url ~ '^/api/uploads/[A-Za-z0-9._/-]+$' AND url NOT LIKE '%..%'
$$;
CREATE FUNCTION pg_temp.has_old_upload(document text) RETURNS boolean LANGUAGE sql IMMUTABLE AS $$
    SELECT EXISTS (
        SELECT 1
        FROM regexp_matches(document, '"(/api/uploads/[^"<>]+)"|''(/api/uploads/[^''<>]+)''', 'g') AS m
        WHERE pg_temp.old_upload(coalesce(m[1], m[2])))
$$;

DELETE FROM legacy_upload_ref WHERE NOT pg_temp.old_upload(url);

INSERT INTO system.storage_location (location_code, display_name, provider_kind, enabled, default_upload,
                                     delivery_mode, delivery_base_url, settings_json)
SELECT 'legacy-uploads', '原站内上传目录', 'local', true, false, 'application-stream', '', '{"root":"./uploads"}'
WHERE EXISTS (SELECT 1 FROM legacy_upload_ref)
ON CONFLICT (location_code) DO NOTHING;

CREATE FUNCTION pg_temp.create_upload_asset(new_owner bigint, locator text, readable_by_anyone boolean) RETURNS bigint
LANGUAGE plpgsql AS $$
DECLARE
    new_key   text := substring(locator FROM length('/api/uploads/') + 1);
    extension text := lower(substring(new_key FROM '\.([A-Za-z0-9]{1,5})$'));
    created   bigint;
BEGIN
    INSERT INTO content.media_asset (owner_id, storage_provider, bucket_name, storage_key, original_filename,
                                     media_kind, mime_type, byte_size, sha256, status, metadata, publicly_readable)
    VALUES (new_owner, 'legacy-uploads', '', new_key, left(regexp_replace(new_key, '^.*/', ''), 255), 'IMAGE',
            CASE extension
                WHEN 'jpg' THEN 'image/jpeg' WHEN 'jpeg' THEN 'image/jpeg' WHEN 'png' THEN 'image/png'
                WHEN 'gif' THEN 'image/gif' WHEN 'webp' THEN 'image/webp'
                ELSE 'application/octet-stream' END,
            0, repeat('0', 64), 'READY',
            jsonb_build_object('legacy', true, 'legacyLocator', locator, 'source', 'legacy_upload_channel'),
            readable_by_anyone)
    RETURNING id INTO created;
    RETURN created;
END $$;

-- 每个地址一个资产：用在公开处的记在最早引用它的人名下、标为公开素材；只出现在主题里的只给本人看
CREATE TEMPORARY TABLE legacy_upload_site_url (
    url      text PRIMARY KEY,
    site_url text NOT NULL
) ON COMMIT DROP;
INSERT INTO legacy_upload_site_url (url, site_url)
SELECT url, '/api/content/media-assets/' || pg_temp.create_upload_asset(owner_id, url, public) || '/content'
FROM (SELECT url,
             coalesce(min(owner_id) FILTER (WHERE public), min(owner_id)) AS owner_id,
             bool_or(public) AS public
      FROM legacy_upload_ref
      GROUP BY url) chosen;

-- 整列就是一个地址的，按地址替换
UPDATE identity.user_account t SET avatar = s.site_url FROM legacy_upload_site_url s WHERE t.avatar = s.url;
UPDATE identity.user_account t SET banner = s.site_url FROM legacy_upload_site_url s WHERE t.banner = s.url;
UPDATE forum.topic t SET cover_image = s.site_url FROM legacy_upload_site_url s WHERE t.cover_image = s.url;
UPDATE forum.topic t
SET preview_images = ARRAY(
    SELECT coalesce(s.site_url, p.url)
    FROM unnest(t.preview_images) WITH ORDINALITY AS p(url, ordinal)
             LEFT JOIN legacy_upload_site_url s ON s.url = p.url
    ORDER BY p.ordinal)
WHERE array_to_string(t.preview_images, ' ') LIKE '%/api/uploads/%';
UPDATE commerce.product_evaluation_image t SET image_url = s.site_url FROM legacy_upload_site_url s WHERE t.image_url = s.url;
UPDATE commerce.merchant t SET logo_url = s.site_url FROM legacy_upload_site_url s WHERE t.logo_url = s.url;
UPDATE commerce.product t SET cover_url = s.site_url FROM legacy_upload_site_url s WHERE t.cover_url = s.url;
UPDATE commerce.product_sku t SET image_url = s.site_url FROM legacy_upload_site_url s WHERE t.image_url = s.url;
UPDATE commerce.product_image t SET image_url = s.site_url FROM legacy_upload_site_url s WHERE t.image_url = s.url;
UPDATE decoration.catalog_item t SET image_url = s.site_url FROM legacy_upload_site_url s WHERE t.image_url = s.url;

-- 正文与主题文档：只换引号里的完整取值，前缀相同的两个地址互不影响
CREATE FUNCTION pg_temp.rewrite_upload_urls(document text) RETURNS text LANGUAGE plpgsql AS $$
DECLARE
    item record;
    result text := document;
BEGIN
    FOR item IN
        SELECT DISTINCT s.url, s.site_url
        FROM regexp_matches(document, '"(/api/uploads/[^"<>]+)"|''(/api/uploads/[^''<>]+)''', 'g') AS m
                 JOIN legacy_upload_site_url s ON s.url = coalesce(m[1], m[2])
    LOOP
        result := replace(result, '"' || item.url || '"', '"' || item.site_url || '"');
        result := replace(result, '''' || item.url || '''', '''' || item.site_url || '''');
    END LOOP;
    RETURN result;
END $$;

UPDATE forum.topic SET content_html = pg_temp.rewrite_upload_urls(content_html)
WHERE content_html LIKE '%/api/uploads/%';
UPDATE forum.reply SET content_html = pg_temp.rewrite_upload_urls(content_html)
WHERE content_html LIKE '%/api/uploads/%';
UPDATE interaction.comment SET content_html = pg_temp.rewrite_upload_urls(content_html)
WHERE content_html LIKE '%/api/uploads/%';
UPDATE theme.user_theme SET settings = pg_temp.rewrite_upload_urls(settings::text)::jsonb
WHERE settings::text LIKE '%/api/uploads/%';

-- 改完核对：原来的上传口能给出的地址一个都不能剩
DO $$
DECLARE
    remaining bigint;
BEGIN
    SELECT (SELECT count(*) FROM identity.user_account
            WHERE pg_temp.old_upload(avatar) OR pg_temp.old_upload(banner))
         + (SELECT count(*) FROM forum.topic t
            WHERE pg_temp.old_upload(t.cover_image)
               OR EXISTS (SELECT 1 FROM unnest(t.preview_images) AS p(url) WHERE pg_temp.old_upload(p.url))
               OR pg_temp.has_old_upload(t.content_html))
         + (SELECT count(*) FROM forum.reply WHERE pg_temp.has_old_upload(content_html))
         + (SELECT count(*) FROM interaction.comment WHERE pg_temp.has_old_upload(content_html))
         + (SELECT count(*) FROM commerce.product_evaluation_image WHERE image_url LIKE '/api/uploads/%')
         + (SELECT count(*) FROM commerce.merchant WHERE pg_temp.old_upload(logo_url))
         + (SELECT count(*) FROM commerce.product WHERE pg_temp.old_upload(cover_url))
         + (SELECT count(*) FROM commerce.product_sku WHERE pg_temp.old_upload(image_url))
         + (SELECT count(*) FROM commerce.product_image WHERE pg_temp.old_upload(image_url))
         + (SELECT count(*) FROM decoration.catalog_item WHERE image_url LIKE '/api/uploads/%')
         + (SELECT count(*) FROM theme.user_theme WHERE pg_temp.has_old_upload(settings::text))
    INTO remaining;
    IF remaining > 0 THEN
        RAISE EXCEPTION 'V96: % rows still point at /api/uploads/', remaining;
    END IF;
END $$;

-- 3. 地址 CHECK 收紧：站内地址只剩媒体资产一种
ALTER TABLE commerce.product_evaluation_image DROP CONSTRAINT ck_product_evaluation_image_url;
ALTER TABLE commerce.product_evaluation_image ADD CONSTRAINT ck_product_evaluation_image_url CHECK (
    image_url ~ '^https://[^[:space:]/@]+/'
    OR image_url ~ '^/api/content/media-assets/[1-9][0-9]{0,17}/content$'
);
ALTER TABLE decoration.catalog_item DROP CONSTRAINT ck_catalog_item_image_url;
ALTER TABLE decoration.catalog_item ADD CONSTRAINT ck_catalog_item_image_url CHECK (
    image_url IS NULL
    OR image_url ~ '^https://[^[:space:]/@]+/'
    OR image_url ~ '^/api/content/media-assets/[1-9][0-9]{0,17}/content$'
);

DROP FUNCTION pg_temp.rewrite_upload_urls(text);
DROP FUNCTION pg_temp.create_upload_asset(bigint, text, boolean);
DROP FUNCTION pg_temp.has_old_upload(text);
DROP FUNCTION pg_temp.old_upload(text);
