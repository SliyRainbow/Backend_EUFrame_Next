-- V95: 旧站上传的文件改由 EUFrame 自己的媒体网关交付。
--
-- 这些文件在 Cloudflare R2 桶 eypabucket 的 uploads/ 下。网关是 file.eqmemory.cn 上的 Worker
-- （infrastructure/cloudflare/media-gateway），只读绑定这个桶；它只认后端签发、绑定到浏览器会话
-- cookie 的短期链接，并按 Fetch Metadata 拒绝直接打开、别的网站与下载工具。
--
-- 1. 新存储位置 r2-legacy（适配器 r2-binding，交付方式 worker-gateway）。签名密钥不进迁移：
--    管理员在后台「存储位置」里填 Worker Token Secret（与 Worker 的 MEDIA_GATEWAY_TOKEN_SECRET 相同）。
--    已有同名位置（例如开发库里提前配好的）原样保留。
-- 2. media_asset.publicly_readable：公开素材（头像、横幅、论坛与商城图片）不挂在作品下也能看。
-- 3. 指向 https://cdn.eqmemory.cn/uploads/ 的 LEGACY_REMOTE 资产改挂 r2-legacy，存储键换成 R2 对象键
--    （按旧站 Worker 的规则逐段百分号解码）。两批导入（bucket_name = wordpress / 空）里同一文件各有一行，
--    各自保留、bucket_name 不动，唯一约束因此不受影响。其余外站外链（今日头条、必应等）不动。
--    wordpress 那批导入时补了占位的 provider_object_id（'MEDIA:' || id），网关只按对象键读桶，
--    带着它的资产交付会被拒绝，改挂时一并清掉（没有代码读它，唯一约束不含它）。
-- 4. 头像、横幅、论坛、商城与正文里写死的旧地址改成站内地址 /api/content/media-assets/{id}/content：
--    每次访问都由内容端点鉴权，再跳到网关链接。正文里只改引号内的属性值，纯文字里提到的旧地址保持原样。
--    - 作品正文（文章与章节）用作者名下的资产：作者再保存时，正文里的站内图必须属于作者
--      （ReferencedAssets）。作者名下没有就给作者补一条（bucket_name = eypabucket）。
--      正文 <img> 里的图按原生规则登记到所在作品（article_asset 的 BODY_IMAGE、literature_chapter_image）。
--    - 公开处优先用不挂在任何作品下的资产，没有就补一条归引用它的用户，并标为公开素材；
--      挂在受限作品下的资产不放开——宁可公开处看不到，也不让受限作品的素材绕过分级。
-- 5. 商品评价图、装扮目录的图片地址 CHECK 认站内媒体资产地址（与 UploadedImageUrls 同口径）。
--
-- 不改作品、帖子与资料的 updated_at：内容没有变，变的只是同一文件的取法。

ALTER TABLE content.media_asset ADD COLUMN publicly_readable boolean NOT NULL DEFAULT false;
COMMENT ON COLUMN content.media_asset.publicly_readable IS
    '公开素材（头像、横幅、论坛与商城图片）：不挂在已发布作品下也允许任何查看者读取；作品素材仍按作品状态与分级判定';

INSERT INTO system.storage_location (location_code, display_name, provider_kind, enabled, default_upload,
                                     delivery_mode, delivery_base_url, settings_json, bucket_name)
VALUES ('r2-legacy', '旧站上传（R2，经媒体网关）', 'r2-binding', true, false, 'worker-gateway',
        'https://file.eqmemory.cn',
        '{"bucket":"eypabucket","workerGatewayAudience":"file.eqmemory.cn","workerGatewayKeyId":"k1"}',
        'eypabucket')
ON CONFLICT (location_code) DO NOTHING;

CREATE FUNCTION pg_temp.legacy_object_key(url text) RETURNS text LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE
    path text := substring(url FROM length('https://cdn.eqmemory.cn/') + 1);
    bytes bytea := ''::bytea;
    i int := 1;
BEGIN
    IF position('%' IN path) = 0 THEN RETURN path; END IF;
    WHILE i <= length(path) LOOP
        IF substr(path, i, 1) = '%' AND substr(path, i + 1, 2) ~ '^[0-9A-Fa-f]{2}$' THEN
            bytes := bytes || decode(substr(path, i + 1, 2), 'hex');
            i := i + 3;
        ELSE
            bytes := bytes || convert_to(substr(path, i, 1), 'UTF8');
            i := i + 1;
        END IF;
    END LOOP;
    RETURN convert_from(bytes, 'UTF8');
END $$;

CREATE FUNCTION pg_temp.site_media_url(asset_id bigint) RETURNS text LANGUAGE sql IMMUTABLE AS $$
    SELECT '/api/content/media-assets/' || asset_id || '/content'
$$;

-- 补建的资产：类型与 MIME 按扩展名，大小与摘要未知（与历次旧站导入同样写 0 与占位摘要）
CREATE FUNCTION pg_temp.create_legacy_asset(new_owner bigint, new_key text, locator text) RETURNS bigint
LANGUAGE plpgsql AS $$
DECLARE
    extension text := lower(substring(new_key FROM '\.([A-Za-z0-9]{1,5})$'));
    created bigint;
BEGIN
    INSERT INTO content.media_asset (owner_id, storage_provider, bucket_name, storage_key, original_filename,
                                     media_kind, mime_type, byte_size, sha256, status, metadata)
    VALUES (new_owner, 'r2-legacy', 'eypabucket', new_key, left(regexp_replace(new_key, '^.*/', ''), 255),
            CASE WHEN extension IN ('jpg', 'jpeg', 'png', 'gif', 'webp', 'avif', 'bmp') THEN 'IMAGE'
                 WHEN extension IN ('mp4', 'webm', 'mov') THEN 'VIDEO'
                 WHEN extension IN ('mp3', 'flac', 'ogg', 'wav', 'm4a', 'aac') THEN 'AUDIO'
                 WHEN extension = 'lrc' THEN 'LYRICS'
                 ELSE 'OTHER' END,
            CASE extension
                WHEN 'jpg' THEN 'image/jpeg' WHEN 'jpeg' THEN 'image/jpeg' WHEN 'png' THEN 'image/png'
                WHEN 'gif' THEN 'image/gif' WHEN 'webp' THEN 'image/webp' WHEN 'avif' THEN 'image/avif'
                WHEN 'bmp' THEN 'image/bmp' WHEN 'mp4' THEN 'video/mp4' WHEN 'webm' THEN 'video/webm'
                WHEN 'mov' THEN 'video/quicktime' WHEN 'mp3' THEN 'audio/mpeg' WHEN 'flac' THEN 'audio/flac'
                WHEN 'ogg' THEN 'audio/ogg' WHEN 'wav' THEN 'audio/wav' WHEN 'm4a' THEN 'audio/mp4'
                WHEN 'aac' THEN 'audio/aac' WHEN 'lrc' THEN 'text/plain'
                ELSE 'application/octet-stream' END,
            0, repeat('0', 64), 'READY',
            jsonb_build_object('legacy', true, 'legacyLocator', locator,
                               'legacyMigrationStatus', 'PENDING_VERIFICATION', 'source', 'legacy_reference'))
    RETURNING id INTO created;
    RETURN created;
END $$;

-- 资产挂在多少个作品下、是否挂在受限作品下
CREATE FUNCTION pg_temp.attachment_count(asset bigint) RETURNS bigint LANGUAGE sql STABLE AS $$
    SELECT count(*) FROM content.article_media WHERE asset_id = asset
$$;
CREATE FUNCTION pg_temp.attached_to_restricted_work(asset bigint) RETURNS boolean LANGUAGE sql STABLE AS $$
    SELECT EXISTS (SELECT 1 FROM content.article_media am JOIN content.article a ON a.id = am.article_id
                   WHERE am.asset_id = asset AND a.content_rating <> 'GENERAL')
$$;

-- 3. 已有资产改挂网关位置
UPDATE content.media_asset
SET storage_provider = 'r2-legacy',
    storage_key = pg_temp.legacy_object_key(storage_key),
    provider_object_id = NULL,
    updated_at = CURRENT_TIMESTAMP,
    version = version + 1
WHERE storage_provider = 'LEGACY_REMOTE'
  AND storage_key LIKE 'https://cdn.eqmemory.cn/uploads/%';

-- 4. 所有写死旧地址的引用。scope：ARTICLE / CHAPTER 是作品正文（owner_id 为作者），PUBLIC 是公开处
--    （owner_id 为引用它的用户）；in_img 标出 <img src> 里的引用，ordinal 是在正文里出现的先后。
CREATE TEMPORARY TABLE legacy_reference (
    url        text    NOT NULL,
    owner_id   bigint  NOT NULL,
    scope      text    NOT NULL,
    article_id bigint,
    chapter_id bigint,
    in_img     boolean NOT NULL DEFAULT false,
    ordinal    bigint  NOT NULL DEFAULT 0
) ON COMMIT DROP;

INSERT INTO legacy_reference (url, owner_id, scope, article_id, ordinal)
SELECT coalesce(m.match[1], m.match[2]), a.author_id, 'ARTICLE', a.id, m.ordinal
FROM content.article a,
     regexp_matches(a.body_html, '"(https://cdn\.eqmemory\.cn/uploads/[^"<>]+)"|''(https://cdn\.eqmemory\.cn/uploads/[^''<>]+)''', 'g')
         WITH ORDINALITY AS m(match, ordinal)
WHERE a.body_html LIKE '%https://cdn.eqmemory.cn/uploads/%';

INSERT INTO legacy_reference (url, owner_id, scope, article_id, chapter_id, ordinal)
SELECT coalesce(m.match[1], m.match[2]), a.author_id, 'CHAPTER', a.id, c.id, m.ordinal
FROM content.literature_chapter c
         JOIN content.article a ON a.id = c.article_id,
     regexp_matches(c.body_html, '"(https://cdn\.eqmemory\.cn/uploads/[^"<>]+)"|''(https://cdn\.eqmemory\.cn/uploads/[^''<>]+)''', 'g')
         WITH ORDINALITY AS m(match, ordinal)
WHERE c.body_html LIKE '%https://cdn.eqmemory.cn/uploads/%';

-- 正文插图：<img ... src="旧地址">，与上面同一组地址，只多一个标记
UPDATE legacy_reference r
SET in_img = true
FROM (
    SELECT a.id AS article_id, NULL::bigint AS chapter_id, coalesce(m[1], m[2]) AS url
    FROM content.article a,
         regexp_matches(a.body_html, '<img\s[^>]*?src\s*=\s*(?:"(https://cdn\.eqmemory\.cn/uploads/[^"<>]+)"|''(https://cdn\.eqmemory\.cn/uploads/[^''<>]+)'')', 'gi') AS m
    UNION
    SELECT c.article_id, c.id, coalesce(m[1], m[2])
    FROM content.literature_chapter c,
         regexp_matches(c.body_html, '<img\s[^>]*?src\s*=\s*(?:"(https://cdn\.eqmemory\.cn/uploads/[^"<>]+)"|''(https://cdn\.eqmemory\.cn/uploads/[^''<>]+)'')', 'gi') AS m
) img
WHERE r.scope IN ('ARTICLE', 'CHAPTER')
  AND r.article_id = img.article_id
  AND r.chapter_id IS NOT DISTINCT FROM img.chapter_id
  AND r.url = img.url;

INSERT INTO legacy_reference (url, owner_id, scope)
SELECT coalesce(m.match[1], m.match[2]), t.author_id, 'PUBLIC'
FROM forum.topic t,
     regexp_matches(t.content_html, '"(https://cdn\.eqmemory\.cn/uploads/[^"<>]+)"|''(https://cdn\.eqmemory\.cn/uploads/[^''<>]+)''', 'g') AS m(match)
WHERE t.content_html LIKE '%https://cdn.eqmemory.cn/uploads/%'
UNION ALL
SELECT coalesce(m.match[1], m.match[2]), r.author_id, 'PUBLIC'
FROM forum.reply r,
     regexp_matches(r.content_html, '"(https://cdn\.eqmemory\.cn/uploads/[^"<>]+)"|''(https://cdn\.eqmemory\.cn/uploads/[^''<>]+)''', 'g') AS m(match)
WHERE r.content_html LIKE '%https://cdn.eqmemory.cn/uploads/%'
UNION ALL
SELECT t.cover_image, t.author_id, 'PUBLIC' FROM forum.topic t WHERE t.cover_image LIKE 'https://cdn.eqmemory.cn/uploads/%'
UNION ALL
SELECT p.url, t.author_id, 'PUBLIC' FROM forum.topic t, unnest(t.preview_images) AS p(url)
WHERE p.url LIKE 'https://cdn.eqmemory.cn/uploads/%'
UNION ALL
SELECT u.avatar, u.id, 'PUBLIC' FROM identity.user_account u WHERE u.avatar LIKE 'https://cdn.eqmemory.cn/uploads/%'
UNION ALL
SELECT u.banner, u.id, 'PUBLIC' FROM identity.user_account u WHERE u.banner LIKE 'https://cdn.eqmemory.cn/uploads/%'
UNION ALL
SELECT p.cover_url, m.owner_user_id, 'PUBLIC'
FROM commerce.product p JOIN commerce.merchant m ON m.id = p.merchant_id
WHERE p.cover_url LIKE 'https://cdn.eqmemory.cn/uploads/%'
UNION ALL
SELECT s.image_url, m.owner_user_id, 'PUBLIC'
FROM commerce.product_sku s JOIN commerce.product p ON p.id = s.product_id JOIN commerce.merchant m ON m.id = p.merchant_id
WHERE s.image_url LIKE 'https://cdn.eqmemory.cn/uploads/%'
UNION ALL
SELECT i.image_url, m.owner_user_id, 'PUBLIC'
FROM commerce.product_image i JOIN commerce.product p ON p.id = i.product_id JOIN commerce.merchant m ON m.id = p.merchant_id
WHERE i.image_url LIKE 'https://cdn.eqmemory.cn/uploads/%'
UNION ALL
SELECT i.image_url, e.author_user_id, 'PUBLIC'
FROM commerce.product_evaluation_image i JOIN commerce.product_evaluation e ON e.id = i.evaluation_id
WHERE i.image_url LIKE 'https://cdn.eqmemory.cn/uploads/%';

-- 每个旧地址对应的对象键；同一对象可能有编码与未编码两种写法
CREATE TEMPORARY TABLE legacy_url (
    url        text PRIMARY KEY,
    object_key text NOT NULL
) ON COMMIT DROP;
INSERT INTO legacy_url (url, object_key)
SELECT DISTINCT url, pg_temp.legacy_object_key(url) FROM legacy_reference;

-- 4a. 作品正文：每个（对象, 作者）一个作者名下的资产，已有的优先挂在作品下最多的那一行
CREATE TEMPORARY TABLE legacy_work_asset (
    object_key text   NOT NULL,
    author_id  bigint NOT NULL,
    locator    text   NOT NULL,
    asset_id   bigint,
    PRIMARY KEY (object_key, author_id)
) ON COMMIT DROP;
INSERT INTO legacy_work_asset (object_key, author_id, locator, asset_id)
SELECT u.object_key, r.owner_id, min(u.url),
       (SELECT ma.id
        FROM content.media_asset ma
        WHERE ma.storage_provider = 'r2-legacy' AND ma.storage_key = u.object_key AND ma.owner_id = r.owner_id
        ORDER BY pg_temp.attachment_count(ma.id) DESC, ma.id
        LIMIT 1)
FROM legacy_reference r
         JOIN legacy_url u ON u.url = r.url
WHERE r.scope IN ('ARTICLE', 'CHAPTER')
GROUP BY u.object_key, r.owner_id;

-- 补建的行都落在 eypabucket 下：同一对象只能补一行，需要给两位作者各补一条时停下来，什么都不改
DO $$
DECLARE
    conflicting bigint;
BEGIN
    SELECT count(*) INTO conflicting
    FROM (SELECT object_key FROM legacy_work_asset WHERE asset_id IS NULL GROUP BY object_key HAVING count(*) > 1) d;
    IF conflicting > 0 THEN
        RAISE EXCEPTION 'V95: % legacy files are used in the bodies of works by different authors who own no asset for them', conflicting;
    END IF;
END $$;

UPDATE legacy_work_asset
SET asset_id = pg_temp.create_legacy_asset(author_id, object_key, locator)
WHERE asset_id IS NULL;

-- 4b. 正文插图按原生规则登记到作品（按出现先后、去重；触发器同步进 article_media）
INSERT INTO content.article_asset (article_id, asset_id, asset_role, position)
SELECT body.article_id, body.asset_id, 'BODY_IMAGE',
       (coalesce(taken.next_position, 0) + row_number() OVER (PARTITION BY body.article_id ORDER BY body.first_seen, body.asset_id) - 1)::int
FROM (
    SELECT r.article_id, w.asset_id, min(r.ordinal) AS first_seen
    FROM legacy_reference r
             JOIN legacy_url u ON u.url = r.url
             JOIN legacy_work_asset w ON w.object_key = u.object_key AND w.author_id = r.owner_id
             JOIN content.media_asset ma ON ma.id = w.asset_id AND ma.media_kind = 'IMAGE'
    WHERE r.scope = 'ARTICLE' AND r.in_img
      AND NOT EXISTS (SELECT 1 FROM content.article_asset x
                      WHERE x.article_id = r.article_id AND x.asset_id = w.asset_id AND x.asset_role = 'BODY_IMAGE')
    GROUP BY r.article_id, w.asset_id
) body
LEFT JOIN (SELECT article_id, max(position) + 1 AS next_position FROM content.article_asset
           WHERE asset_role = 'BODY_IMAGE' GROUP BY article_id) taken ON taken.article_id = body.article_id;

INSERT INTO content.literature_chapter_image (chapter_id, asset_id, position)
SELECT chapter_id, asset_id, (row_number() OVER (PARTITION BY chapter_id ORDER BY first_seen, asset_id) - 1)::int
FROM (
    SELECT r.chapter_id, w.asset_id, min(r.ordinal) AS first_seen
    FROM legacy_reference r
             JOIN legacy_url u ON u.url = r.url
             JOIN legacy_work_asset w ON w.object_key = u.object_key AND w.author_id = r.owner_id
             JOIN content.media_asset ma ON ma.id = w.asset_id AND ma.media_kind = 'IMAGE'
    WHERE r.scope = 'CHAPTER' AND r.in_img
    GROUP BY r.chapter_id, w.asset_id
) body
ON CONFLICT (chapter_id, asset_id) DO NOTHING;

-- 4c. 公开处：每个对象一个资产。先挑不挂在受限作品下的，再挑挂得最少的（独立的素材行），再按 id
CREATE TEMPORARY TABLE legacy_public_asset (
    object_key text PRIMARY KEY,
    owner_id   bigint NOT NULL,
    locator    text   NOT NULL,
    asset_id   bigint
) ON COMMIT DROP;
INSERT INTO legacy_public_asset (object_key, owner_id, locator, asset_id)
SELECT u.object_key, min(r.owner_id), min(u.url),
       (SELECT ma.id
        FROM content.media_asset ma
        WHERE ma.storage_provider = 'r2-legacy' AND ma.storage_key = u.object_key
        ORDER BY pg_temp.attached_to_restricted_work(ma.id), pg_temp.attachment_count(ma.id), ma.id
        LIMIT 1)
FROM legacy_reference r
         JOIN legacy_url u ON u.url = r.url
WHERE r.scope = 'PUBLIC'
GROUP BY u.object_key;

UPDATE legacy_public_asset
SET asset_id = pg_temp.create_legacy_asset(owner_id, object_key, locator)
WHERE asset_id IS NULL;

-- 4d. 公开处用到的资产标为公开素材；挂在受限作品下的不放开（迁移时一个都没有，规则仍要守住）
UPDATE content.media_asset ma
SET publicly_readable = true
FROM legacy_public_asset p
WHERE ma.id = p.asset_id
  AND NOT pg_temp.attached_to_restricted_work(ma.id);

-- 5. 地址 CHECK 先放宽，再改写那些列
ALTER TABLE commerce.product_evaluation_image DROP CONSTRAINT ck_product_evaluation_image_url;
ALTER TABLE commerce.product_evaluation_image ADD CONSTRAINT ck_product_evaluation_image_url CHECK (
    image_url ~ '^https://[^[:space:]/@]+/'
    OR (image_url ~ '^/api/uploads/[A-Za-z0-9._/-]+$' AND image_url NOT LIKE '%..%')
    OR image_url ~ '^/api/content/media-assets/[1-9][0-9]{0,17}/content$'
);
ALTER TABLE decoration.catalog_item DROP CONSTRAINT ck_catalog_item_image_url;
ALTER TABLE decoration.catalog_item ADD CONSTRAINT ck_catalog_item_image_url CHECK (
    image_url IS NULL
    OR image_url ~ '^https://[^[:space:]/@]+/'
    OR (image_url ~ '^/api/uploads/[A-Za-z0-9._/-]+$' AND image_url NOT LIKE '%..%')
    OR image_url ~ '^/api/content/media-assets/[1-9][0-9]{0,17}/content$'
);

-- 整列就是一个地址的公开处，按地址换成站内地址
CREATE TEMPORARY TABLE legacy_public_url (
    url      text PRIMARY KEY,
    site_url text NOT NULL
) ON COMMIT DROP;
INSERT INTO legacy_public_url (url, site_url)
SELECT u.url, pg_temp.site_media_url(p.asset_id)
FROM legacy_url u JOIN legacy_public_asset p ON p.object_key = u.object_key;

UPDATE identity.user_account t SET avatar = s.site_url FROM legacy_public_url s WHERE t.avatar = s.url;
UPDATE identity.user_account t SET banner = s.site_url FROM legacy_public_url s WHERE t.banner = s.url;
UPDATE forum.topic t SET cover_image = s.site_url FROM legacy_public_url s WHERE t.cover_image = s.url;
UPDATE forum.topic t
SET preview_images = ARRAY(
    SELECT coalesce(s.site_url, p.url)
    FROM unnest(t.preview_images) WITH ORDINALITY AS p(url, ordinal)
             LEFT JOIN legacy_public_url s ON s.url = p.url
    ORDER BY p.ordinal)
WHERE array_to_string(t.preview_images, ' ') LIKE '%https://cdn.eqmemory.cn/uploads/%';
UPDATE commerce.product t SET cover_url = s.site_url FROM legacy_public_url s WHERE t.cover_url = s.url;
UPDATE commerce.product_sku t SET image_url = s.site_url FROM legacy_public_url s WHERE t.image_url = s.url;
UPDATE commerce.product_image t SET image_url = s.site_url FROM legacy_public_url s WHERE t.image_url = s.url;
UPDATE commerce.product_evaluation_image t SET image_url = s.site_url FROM legacy_public_url s WHERE t.image_url = s.url;

-- 正文：只换引号里的完整属性值，前缀相同的两个地址互不影响。work_author 为空时是公开处的正文
CREATE FUNCTION pg_temp.rewrite_legacy_urls(html text, work_author bigint) RETURNS text LANGUAGE plpgsql AS $$
DECLARE
    item record;
    result text := html;
BEGIN
    FOR item IN
        SELECT DISTINCT u.url, pg_temp.site_media_url(coalesce(w.asset_id, p.asset_id)) AS site_url
        FROM regexp_matches(html, '"(https://cdn\.eqmemory\.cn/uploads/[^"<>]+)"|''(https://cdn\.eqmemory\.cn/uploads/[^''<>]+)''', 'g') AS m
                 JOIN legacy_url u ON u.url = coalesce(m[1], m[2])
                 LEFT JOIN legacy_work_asset w ON work_author IS NOT NULL AND w.object_key = u.object_key AND w.author_id = work_author
                 LEFT JOIN legacy_public_asset p ON work_author IS NULL AND p.object_key = u.object_key
        WHERE coalesce(w.asset_id, p.asset_id) IS NOT NULL
    LOOP
        result := replace(result, '"' || item.url || '"', '"' || item.site_url || '"');
        result := replace(result, '''' || item.url || '''', '''' || item.site_url || '''');
    END LOOP;
    RETURN result;
END $$;

UPDATE content.article SET body_html = pg_temp.rewrite_legacy_urls(body_html, author_id)
WHERE body_html LIKE '%https://cdn.eqmemory.cn/uploads/%';
UPDATE content.literature_chapter c SET body_html = pg_temp.rewrite_legacy_urls(c.body_html, a.author_id)
FROM content.article a
WHERE a.id = c.article_id AND c.body_html LIKE '%https://cdn.eqmemory.cn/uploads/%';
UPDATE forum.topic SET content_html = pg_temp.rewrite_legacy_urls(content_html, NULL)
WHERE content_html LIKE '%https://cdn.eqmemory.cn/uploads/%';
UPDATE forum.reply SET content_html = pg_temp.rewrite_legacy_urls(content_html, NULL)
WHERE content_html LIKE '%https://cdn.eqmemory.cn/uploads/%';

-- 改完核对：资产与地址列里不能再有旧地址；正文只允许纯文字里的提及
DO $$
DECLARE
    remaining bigint;
BEGIN
    SELECT (SELECT count(*) FROM content.media_asset
            WHERE storage_provider = 'LEGACY_REMOTE' AND storage_key LIKE 'https://cdn.eqmemory.cn/uploads/%')
         + (SELECT count(*) FROM identity.user_account
            WHERE avatar LIKE 'https://cdn.eqmemory.cn/uploads/%' OR banner LIKE 'https://cdn.eqmemory.cn/uploads/%')
         + (SELECT count(*) FROM forum.topic
            WHERE cover_image LIKE 'https://cdn.eqmemory.cn/uploads/%'
               OR array_to_string(preview_images, ' ') LIKE '%https://cdn.eqmemory.cn/uploads/%'
               OR content_html ~ '["''](https://cdn\.eqmemory\.cn/uploads/)')
         + (SELECT count(*) FROM forum.reply WHERE content_html ~ '["''](https://cdn\.eqmemory\.cn/uploads/)')
         + (SELECT count(*) FROM content.article WHERE body_html ~ '["''](https://cdn\.eqmemory\.cn/uploads/)')
         + (SELECT count(*) FROM content.literature_chapter WHERE body_html ~ '["''](https://cdn\.eqmemory\.cn/uploads/)')
         + (SELECT count(*) FROM commerce.product WHERE cover_url LIKE 'https://cdn.eqmemory.cn/uploads/%')
         + (SELECT count(*) FROM commerce.product_sku WHERE image_url LIKE 'https://cdn.eqmemory.cn/uploads/%')
         + (SELECT count(*) FROM commerce.product_image WHERE image_url LIKE 'https://cdn.eqmemory.cn/uploads/%')
         + (SELECT count(*) FROM commerce.product_evaluation_image WHERE image_url LIKE 'https://cdn.eqmemory.cn/uploads/%')
    INTO remaining;
    IF remaining > 0 THEN
        RAISE EXCEPTION 'V95: % rows still point at https://cdn.eqmemory.cn/uploads/', remaining;
    END IF;
    SELECT count(*) INTO remaining FROM content.media_asset
    WHERE storage_provider = 'r2-legacy' AND provider_object_id IS NOT NULL;
    IF remaining > 0 THEN
        RAISE EXCEPTION 'V95: % gateway assets carry a provider object id the gateway cannot read', remaining;
    END IF;
END $$;

DROP FUNCTION pg_temp.rewrite_legacy_urls(text, bigint);
DROP FUNCTION pg_temp.attached_to_restricted_work(bigint);
DROP FUNCTION pg_temp.attachment_count(bigint);
DROP FUNCTION pg_temp.create_legacy_asset(bigint, text, text);
DROP FUNCTION pg_temp.site_media_url(bigint);
DROP FUNCTION pg_temp.legacy_object_key(text);
