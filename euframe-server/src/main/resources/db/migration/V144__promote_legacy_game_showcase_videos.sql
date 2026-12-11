-- 历史游戏作品中的实机演示与宣传预告视频此前在旧站离线迁移时记入 content.article_asset (asset_role = 'ATTACHMENT')。
-- 补齐游戏宣传展示媒体能力后，将符合以下全部条件的遗留游戏视频升格为 PROMOTION 角色，供详情页首屏轮播与创作中心统一管理：
--   1. 所属作品为未删除的 GAME 文章；
--   2. 关联资产为 READY 状态的 VIDEO；
--   3. 未在作品正文中以内联媒体地址引用，且未配置任何受限下载门禁（仅无下载记录或默认 ALLOW）；
--   4. 同一作品下尚未存在同 asset_id 的 PROMOTION 记录。
--
-- 为满足 uk_article_asset_role_position (article_id, asset_role, position) 唯一约束且保持「宣传视频在前、实机截图在后」的展示顺序：
--   第一步：将受影响作品已有的 PROMOTION 记录临时平移至 +1000000 区间；
--   第二步：将符合条件的历史预览视频升格为 PROMOTION 并按原相对顺序排入 0..k-1；
--   第三步：将受影响作品原有的 PROMOTION 截图顺延排入 k..k+m-1；
--   第四步：独立语句清理这些升格视频在 article_download 中遗留的冗余默认 ALLOW 记录（仅当该资产在同作品下无其他角色引用时）。

WITH eligible_videos AS (
    SELECT
        aa.id,
        aa.article_id,
        aa.asset_id,
        row_number() OVER (PARTITION BY aa.article_id ORDER BY aa.position, aa.id) - 1 AS new_position
    FROM content.article_asset aa
    JOIN content.article a ON a.id = aa.article_id
    JOIN content.media_asset ma ON ma.id = aa.asset_id
    WHERE a.article_type = 'GAME'
      AND a.deleted_at IS NULL
      AND aa.asset_role = 'ATTACHMENT'
      AND ma.media_kind = 'VIDEO'
      AND ma.status = 'READY'
      AND COALESCE(a.body_html, '') NOT LIKE '%/media/' || aa.asset_id::text || '/%'
      AND COALESCE(a.body_html, '') NOT LIKE '%/media-assets/' || aa.asset_id::text || '/%'
      AND NOT EXISTS (
          SELECT 1
          FROM content.article_download d
          WHERE d.article_id = a.id
            AND d.asset_id = aa.asset_id
            AND d.policy <> 'ALLOW'
      )
      AND NOT EXISTS (
          SELECT 1
          FROM content.article_asset existing
          WHERE existing.article_id = a.id
            AND existing.asset_id = aa.asset_id
            AND existing.asset_role = 'PROMOTION'
      )
),
affected_articles AS (
    SELECT DISTINCT article_id FROM eligible_videos
)
UPDATE content.article_asset aa
SET position = aa.position + 1000000
FROM affected_articles target
WHERE aa.article_id = target.article_id
  AND aa.asset_role = 'PROMOTION'
  AND aa.position < 1000000;

WITH eligible_videos AS (
    SELECT
        aa.id,
        aa.article_id,
        aa.asset_id,
        row_number() OVER (PARTITION BY aa.article_id ORDER BY aa.position, aa.id) - 1 AS new_position
    FROM content.article_asset aa
    JOIN content.article a ON a.id = aa.article_id
    JOIN content.media_asset ma ON ma.id = aa.asset_id
    WHERE a.article_type = 'GAME'
      AND a.deleted_at IS NULL
      AND aa.asset_role = 'ATTACHMENT'
      AND ma.media_kind = 'VIDEO'
      AND ma.status = 'READY'
      AND COALESCE(a.body_html, '') NOT LIKE '%/media/' || aa.asset_id::text || '/%'
      AND COALESCE(a.body_html, '') NOT LIKE '%/media-assets/' || aa.asset_id::text || '/%'
      AND NOT EXISTS (
          SELECT 1
          FROM content.article_download d
          WHERE d.article_id = a.id
            AND d.asset_id = aa.asset_id
            AND d.policy <> 'ALLOW'
      )
      AND NOT EXISTS (
          SELECT 1
          FROM content.article_asset existing
          WHERE existing.article_id = a.id
            AND existing.asset_id = aa.asset_id
            AND existing.asset_role = 'PROMOTION'
      )
)
UPDATE content.article_asset aa
SET asset_role = 'PROMOTION',
    position = ev.new_position
FROM eligible_videos ev
WHERE aa.id = ev.id;

WITH shifted_promotions AS (
    SELECT
        aa.id,
        (
            SELECT count(*)
            FROM content.article_asset v
            WHERE v.article_id = aa.article_id
              AND v.asset_role = 'PROMOTION'
              AND v.position < 1000000
        ) + row_number() OVER (PARTITION BY aa.article_id ORDER BY aa.position, aa.id) - 1 AS final_position
    FROM content.article_asset aa
    WHERE aa.asset_role = 'PROMOTION'
      AND aa.position >= 1000000
)
UPDATE content.article_asset aa
SET position = sp.final_position
FROM shifted_promotions sp
WHERE aa.id = sp.id;

DELETE FROM content.article_download d
WHERE d.policy = 'ALLOW'
  AND EXISTS (
      SELECT 1
      FROM content.article a
      JOIN content.article_asset aa ON aa.article_id = a.id AND aa.asset_id = d.asset_id
      JOIN content.media_asset ma ON ma.id = d.asset_id
      WHERE a.id = d.article_id
        AND a.article_type = 'GAME'
        AND a.deleted_at IS NULL
        AND aa.asset_role = 'PROMOTION'
        AND ma.media_kind = 'VIDEO'
        AND COALESCE(a.body_html, '') NOT LIKE '%/media/' || aa.asset_id::text || '/%'
        AND COALESCE(a.body_html, '') NOT LIKE '%/media-assets/' || aa.asset_id::text || '/%'
  )
  AND NOT EXISTS (
      SELECT 1
      FROM content.article_media am
      WHERE am.article_id = d.article_id
        AND am.asset_id = d.asset_id
        AND am.role NOT IN ('PROMOTION', 'DOWNLOAD')
  );
