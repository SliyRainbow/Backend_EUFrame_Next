-- ============================================================================
-- V77：老站图集的正文图片转成图集图片
-- ============================================================================
-- 老站有一部分图集没有结构化图片，图直接写在正文里（开发库 9 部、共 74 张）。
-- 新站的图集有专门的展示区（灯箱、下载、封面回退都只认 gallery_image），
-- 作品说明也不再允许插图——这些老图集不转，作者一编辑就无法保存。
--
-- 规则：
--   * 只处理「没有任何 gallery_image、正文里有 <img>」的图集；转完它们就有了图片，再跑一次什么也不做。
--   * 地址优先取 data-full-url（原图）：老站正文里的 src 常是缩略图（-677x1024 之类）。
--   * 图片资产必须归作者——作者之后编辑图集时，写入校验要求引用的资产属于本人。
--     作者名下已有同地址的图片就复用；没有就按老数据的做法补一条 LEGACY_REMOTE 记录
--     （与 wordpress_zib_other_data 那批一样在空 bucket 下，sha256 全零、byte_size 0，metadata 标明来源）。
--     空 bucket 下同地址若已被别人占用则无法补记录：这种情况整份迁移报错回滚，交给人工处理。
--   * 正文去掉 <img>，以及因此变空的 <a>、<p>；文字原样保留，search_text 只含文字，不受影响。
--   * version + 1，打开着的编辑器保存时会得到冲突提示；updated_at 不动——数据整理不该改变「最近更新」的排序。

CREATE TEMP TABLE v77_gallery_body_image ON COMMIT DROP AS
WITH targets AS (
    SELECT a.id, a.author_id, a.body_html
    FROM content.article a
    WHERE a.article_type = 'GALLERY'
      AND a.deleted_at IS NULL
      AND a.body_html ~* '<img\s'
      AND NOT EXISTS (SELECT 1 FROM content.gallery_image image WHERE image.article_id = a.id)
), tags AS (
    SELECT t.id AS article_id, t.author_id, m.ord, m.tag[1] AS tag
    FROM targets t,
         LATERAL regexp_matches(t.body_html, '(<img\s[^>]*>)', 'gi') WITH ORDINALITY AS m(tag, ord)
), urls AS (
    SELECT article_id, author_id, ord,
           COALESCE(substring(tag from 'data-full-url="(https?://[^"]+)"'), substring(tag from '\ssrc="(https?://[^"]+)"')) AS url
    FROM tags
)
SELECT DISTINCT ON (article_id, url) article_id, author_id, ord, url
FROM urls
WHERE url IS NOT NULL
ORDER BY article_id, url, ord;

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
FROM v77_gallery_body_image image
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
        SELECT 1 FROM v77_gallery_body_image image
        WHERE NOT EXISTS (
            SELECT 1 FROM content.media_asset asset
            WHERE asset.storage_key = image.url AND asset.owner_id = image.author_id
              AND asset.media_kind = 'IMAGE' AND asset.status = 'READY'
        )
    ) THEN
        RAISE EXCEPTION 'V77: 有老图集的正文图片找不到归作者的资产（同地址已被其他账号占用），整份迁移回滚';
    END IF;
END $$;

INSERT INTO content.gallery_article (article_id)
SELECT DISTINCT article_id FROM v77_gallery_body_image
ON CONFLICT (article_id) DO NOTHING;

INSERT INTO content.gallery_image (article_id, image_asset_id, position)
SELECT image.article_id, asset.id, image.ord - 1
FROM v77_gallery_body_image image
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
WHERE a.id IN (SELECT DISTINCT article_id FROM v77_gallery_body_image);
