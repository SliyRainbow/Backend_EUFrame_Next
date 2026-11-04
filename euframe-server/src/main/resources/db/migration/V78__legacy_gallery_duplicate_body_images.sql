-- ============================================================================
-- V78：已有图集图片的老图集，清掉正文里的图片
-- ============================================================================
-- V77 只处理了「没有任何 gallery_image」的老图集。另有一批老图集（开发库 14 部）既有结构化图片、
-- 正文里又把图片放了一遍：435 张正文图里 434 张就是图集里已有的图（同一地址），1 张不在图集里（外站图）。
-- 读者页一直在有结构化图片时隐藏正文图，看不出问题；但作品说明已不允许插图，作者一编辑就无法保存，
-- 得先手动删掉上百张图。
--
-- 规则（与 V77 互补，只处理「已有 gallery_image、正文里有 <img>」的图集；转完正文就没有图了，再跑一次什么也不做）：
--   * 地址取法与 V77 相同：data-full-url（原图）优先，其次 src。
--   * 地址已是本图集某张图片资产的 storage_key：重复，直接从正文去掉。
--   * 不在图集里的：按 V77 的办法找或补一条归作者的资产，按正文出现顺序追加到图集末尾。
--   * 正文去掉 <img>，以及因此变空的 <a>、<p>；version + 1，updated_at 不动。

CREATE TEMP TABLE v78_gallery_extra_image ON COMMIT DROP AS
WITH targets AS (
    SELECT a.id, a.author_id, a.body_html
    FROM content.article a
    WHERE a.article_type = 'GALLERY'
      AND a.deleted_at IS NULL
      AND a.body_html ~* '<img\s'
      AND EXISTS (SELECT 1 FROM content.gallery_image image WHERE image.article_id = a.id)
), tags AS (
    SELECT t.id AS article_id, t.author_id, m.ord, m.tag[1] AS tag
    FROM targets t,
         LATERAL regexp_matches(t.body_html, '(<img\s[^>]*>)', 'gi') WITH ORDINALITY AS m(tag, ord)
), urls AS (
    SELECT article_id, author_id, ord,
           COALESCE(substring(tag from 'data-full-url="(https?://[^"]+)"'), substring(tag from '\ssrc="(https?://[^"]+)"')) AS url
    FROM tags
)
SELECT DISTINCT ON (u.article_id, u.url) u.article_id, u.author_id, u.ord, u.url
FROM urls u
WHERE u.url IS NOT NULL
  AND NOT EXISTS (
      SELECT 1
      FROM content.gallery_image image
      JOIN content.media_asset asset ON asset.id = image.image_asset_id
      WHERE image.article_id = u.article_id AND asset.storage_key = u.url
  )
ORDER BY u.article_id, u.url, u.ord;

INSERT INTO content.media_asset (
    owner_id, storage_provider, bucket_name, storage_key, original_filename,
    media_kind, mime_type, byte_size, sha256, status, metadata
)
SELECT DISTINCT ON (image.author_id, image.url)
       image.author_id, 'LEGACY_REMOTE', '', image.url,
       left(regexp_replace(image.url, '^.*/', ''), 255),
       'IMAGE',
       CASE lower(substring(image.url from '\.([A-Za-z0-9]+)$'))
           WHEN 'png' THEN 'image/png'
           WHEN 'gif' THEN 'image/gif'
           WHEN 'webp' THEN 'image/webp'
           ELSE 'image/jpeg'
       END,
       0, repeat('0', 64), 'READY',
       jsonb_build_object(
           'legacy', true, 'source', 'gallery_body_image', 'legacyArticleId', image.article_id,
           'malwareScanned', false, 'sha256Verified', false
       )
FROM v78_gallery_extra_image image
WHERE NOT EXISTS (
    SELECT 1 FROM content.media_asset asset
    WHERE asset.storage_key = image.url AND asset.owner_id = image.author_id
      AND asset.media_kind = 'IMAGE' AND asset.status = 'READY'
)
ORDER BY image.author_id, image.url, image.article_id
ON CONFLICT (storage_provider, bucket_name, storage_key) DO NOTHING;

DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM v78_gallery_extra_image image
        WHERE NOT EXISTS (
            SELECT 1 FROM content.media_asset asset
            WHERE asset.storage_key = image.url AND asset.owner_id = image.author_id
              AND asset.media_kind = 'IMAGE' AND asset.status = 'READY'
        )
    ) THEN
        RAISE EXCEPTION 'V78: 有老图集的正文图片找不到归作者的资产（同地址已被其他账号占用），整份迁移回滚';
    END IF;
END $$;

INSERT INTO content.gallery_image (article_id, image_asset_id, position)
SELECT image.article_id, asset.id,
       last_position.value + row_number() OVER (PARTITION BY image.article_id ORDER BY image.ord)
FROM v78_gallery_extra_image image
CROSS JOIN LATERAL (
    SELECT max(existing.position) AS value
    FROM content.gallery_image existing
    WHERE existing.article_id = image.article_id
) last_position
CROSS JOIN LATERAL (
    SELECT candidate.id
    FROM content.media_asset candidate
    WHERE candidate.storage_key = image.url AND candidate.owner_id = image.author_id
      AND candidate.media_kind = 'IMAGE' AND candidate.status = 'READY'
    ORDER BY candidate.id
    LIMIT 1
) asset;

UPDATE content.article a
SET body_html = regexp_replace(
        regexp_replace(
            regexp_replace(a.body_html, '<img\s[^>]*>', '', 'gi'),
            '<a\s[^>]*>\s*</a>', '', 'gi'),
        '<p>(\s|&nbsp;)*</p>', '', 'gi'),
    version = a.version + 1
WHERE a.article_type = 'GALLERY'
  AND a.deleted_at IS NULL
  AND a.body_html ~* '<img\s'
  AND EXISTS (SELECT 1 FROM content.gallery_image image WHERE image.article_id = a.id);
