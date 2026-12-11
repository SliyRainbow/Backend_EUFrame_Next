-- 清理旧站迁移时因 WordPress 附件归属串稿而误挂到游戏作品下的跨稿视频，并为缺省说明的宣传视频回填可读标题：
--   1. 若某条 GAME 作品的 PROMOTION 视频同时作为另一部未删除 VIDEO 作品的正式分集片源 (content.video_episode)，
--      则判定为历史附件串稿脏记录并移除该游戏侧的 PROMOTION 关联；
--   2. 对清理后序号出现空洞的 GAME 作品重新紧凑编排 PROMOTION 序号 (0..n-1)；
--   3. 为尚未填写 caption 的 GAME PROMOTION 视频从原始文件名提取可读标题（剥离时间戳前缀与扩展名，跳过图站标签串与相机流水号）。

DELETE FROM content.article_asset aa
USING content.article a, content.media_asset ma
WHERE aa.article_id = a.id
  AND aa.asset_id = ma.id
  AND a.article_type = 'GAME'
  AND a.deleted_at IS NULL
  AND aa.asset_role = 'PROMOTION'
  AND ma.media_kind = 'VIDEO'
  AND EXISTS (
      SELECT 1
      FROM content.video_episode ve
      JOIN content.article va ON va.id = ve.article_id
      WHERE ve.video_asset_id = aa.asset_id
        AND va.id <> a.id
        AND va.deleted_at IS NULL
  );

WITH gapped_articles AS (
    SELECT aa.article_id
    FROM content.article_asset aa
    JOIN content.article a ON a.id = aa.article_id
    WHERE a.article_type = 'GAME'
      AND aa.asset_role = 'PROMOTION'
    GROUP BY aa.article_id
    HAVING count(*) <> max(aa.position) + 1 OR min(aa.position) <> 0
)
UPDATE content.article_asset aa
SET position = aa.position + 1000000
FROM gapped_articles ga
WHERE aa.article_id = ga.article_id
  AND aa.asset_role = 'PROMOTION'
  AND aa.position < 1000000;

WITH reindexed AS (
    SELECT
        aa.id,
        row_number() OVER (PARTITION BY aa.article_id ORDER BY aa.position, aa.id) - 1 AS new_position
    FROM content.article_asset aa
    WHERE aa.asset_role = 'PROMOTION'
      AND aa.position >= 1000000
)
UPDATE content.article_asset aa
SET position = r.new_position
FROM reindexed r
WHERE aa.id = r.id;

WITH derived_captions AS (
    SELECT
        aa.id,
        left(
            btrim(
                regexp_replace(
                    regexp_replace(ma.original_filename, '\.[A-Za-z0-9]{2,5}$', ''),
                    '^(?:[0-9]{14,17}-)+',
                    ''
                )
            ),
            120
        ) AS candidate
    FROM content.article_asset aa
    JOIN content.article a ON a.id = aa.article_id
    JOIN content.media_asset ma ON ma.id = aa.asset_id
    WHERE a.article_type = 'GAME'
      AND a.deleted_at IS NULL
      AND aa.asset_role = 'PROMOTION'
      AND ma.media_kind = 'VIDEO'
      AND btrim(COALESCE(aa.caption, '')) = ''
)
UPDATE content.article_asset aa
SET caption = dc.candidate
FROM derived_captions dc
WHERE aa.id = dc.id
  AND dc.candidate <> ''
  AND dc.candidate !~ '^(?:[0-9]+__|studio_video_[0-9]+$|VID_[0-9_-]+$|video[0-9_-]*$)';
