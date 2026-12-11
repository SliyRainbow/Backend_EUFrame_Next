-- 修复 4 篇存量已发布视频作品的历史 404 死链剧集、最新片源同步与补传媒体元数据：
--   1. 《【原创PMV】蹦蹦跳跳小马驹 （Jumping Pony）》（article_id = 685，作者 UNIGITA）：
--      原对象存储路径 uploads/2024/12/20241208110907585-Jumping-Pony-PMV-EQM.mov 已按原键名补传至 R2，
--      在保留原原作者归属（owner_id = article.author_id）的前提下，补齐真实字节大小、SHA-256、分辨率（1280x720）与毫秒时长（50048ms），
--      并同步剧集时长，确保新旧两站同时恢复播放且原作者可在个人媒体库中正常检索与管理该文件。
--   2. 《【PMV】 天琴的人类学动画版（anthropology）》（article_id = 270，作者 IceApple）：
--      依据旧站最新记录，将 R2 中已上传的 uploads/2026/07/20260724013554856-熟天琴的人类学.mp4 注册至原作者名下，
--      替换原失效的 P1 死链剧集、下载项与附件引用，保留 P2 分镜花絮，并将已无任何引用的失效旧资产标记为 DELETED。
--   3. 《基督山黛西-壹（A STORY TOLD ）》（article_id = 234，作者 Fish Food）：
--      清理旧站已废弃删除的 H.265 死链（P1）及其冗余下载/附件引用，将完好的 H.264 熟肉版与生肉版依次顺移为 P1（position = 0）与 P2（position = 1），
--      并将已无引用的失效旧资产标记为 DELETED。
--   4. 《【纪录片】最后一次Bronycon：对马圈的一次重新审视》（article_id = 643，作者 Fish Food）：
--      清理旧站首传已删除的初版死链（P1）及旧版字幕下载引用，将完好的最终熟肉版与生肉资源依次顺移为 P1（position = 0）与 P2（position = 1），
--      保留生肉资源剧集挂载的最终版 ASS 字幕并补齐字幕字节数，同时将已无引用的失效视频资产标记为 DELETED。
--
-- 幂等与环境隔离约束：
--   - 所有写入均校验目标 article_id、article_type = 'VIDEO' 及具体 storage_key，在空白测试库或合成测试夹具下零误匹配；
--   - 执行新增资产前自动向前校准 content.media_asset 自增序列；
--   - 仅在解除全部业务引用且确认不存在任何残留引用后，才将对象存储中已 404 的历史死链资产置为 DELETED。

DO $$
DECLARE
    max_asset_id bigint;
BEGIN
    SELECT COALESCE(max(id), 0) INTO max_asset_id FROM content.media_asset;
    IF max_asset_id > 0 THEN
        PERFORM setval(
            pg_get_serial_sequence('content.media_asset', 'id'),
            GREATEST(max_asset_id, (SELECT last_value FROM content.media_asset_id_seq)),
            true
        );
    END IF;
END $$;

-- ============================================================================
-- 1. article_id = 685：《【原创PMV】蹦蹦跳跳小马驹 （Jumping Pony）》原路径补传元数据回填
-- ============================================================================
UPDATE content.media_asset ma
SET owner_id = COALESCE(
        (SELECT a.author_id FROM content.article a WHERE a.id = 685 AND a.article_type = 'VIDEO'),
        ma.owner_id
    ),
    mime_type = 'video/mp4',
    byte_size = 7899859,
    sha256 = '3f90404a05036fcac5f26efea1863a1c26b0fe5b27a3f7336e47ae7efb19b79a',
    width = 1280,
    height = 720,
    duration_ms = 50048,
    metadata = jsonb_set(ma.metadata, '{sha256Verified}', 'true'::jsonb),
    version = ma.version + 1
WHERE ma.storage_location_code = 'r2-primary'
  AND ma.media_kind = 'VIDEO'
  AND ma.storage_key = 'uploads/2024/12/20241208110907585-Jumping-Pony-PMV-EQM.mov'
  AND (ma.duration_ms IS DISTINCT FROM 50048 OR ma.byte_size IS DISTINCT FROM 7899859);

UPDATE content.video_episode ve
SET duration_ms = ma.duration_ms,
    version = ve.version + 1
FROM content.media_asset ma
WHERE ve.article_id = 685
  AND ve.video_asset_id = ma.id
  AND ma.storage_key = 'uploads/2024/12/20241208110907585-Jumping-Pony-PMV-EQM.mov'
  AND ma.duration_ms IS NOT NULL
  AND ve.duration_ms IS DISTINCT FROM ma.duration_ms;

-- ============================================================================
-- 2. article_id = 270：《【PMV】 天琴的人类学动画版（anthropology）》同步最新熟肉片源
-- ============================================================================
INSERT INTO content.media_asset (
    owner_id, storage_location_code, bucket_name, storage_key, original_filename,
    media_kind, mime_type, byte_size, sha256, width, height, duration_ms,
    status, publicly_readable, metadata
)
SELECT a.author_id,
       'r2-primary',
       'eypabucket',
       'uploads/2026/07/20260724013554856-熟天琴的人类学.mp4',
       '20260724013554856-熟天琴的人类学.mp4',
       'VIDEO',
       'video/mp4',
       9622417,
       '833769a92e27c31911eb8ff6cf81f2009e14a8411099eb79c41596875aa38bee',
       1280,
       720,
       158151,
       'READY',
       false,
       '{"legacy": true, "sha256Verified": true}'::jsonb
FROM content.article a
WHERE a.id = 270
  AND a.article_type = 'VIDEO'
  AND NOT EXISTS (
      SELECT 1
      FROM content.media_asset existing
      WHERE existing.storage_location_code = 'r2-primary'
        AND existing.storage_key = 'uploads/2026/07/20260724013554856-熟天琴的人类学.mp4'
  );

-- 确保该资产如已存在，其归属人也与作品 270 的作者一致
UPDATE content.media_asset ma
SET owner_id = a.author_id,
    duration_ms = COALESCE(ma.duration_ms, 158151),
    byte_size = CASE WHEN ma.byte_size = 0 THEN 9622417 ELSE ma.byte_size END,
    width = COALESCE(ma.width, 1280),
    height = COALESCE(ma.height, 720),
    version = ma.version + 1
FROM content.article a
WHERE a.id = 270
  AND a.article_type = 'VIDEO'
  AND ma.storage_location_code = 'r2-primary'
  AND ma.storage_key = 'uploads/2026/07/20260724013554856-熟天琴的人类学.mp4'
  AND (ma.owner_id IS DISTINCT FROM a.author_id OR ma.duration_ms IS NULL OR ma.byte_size = 0);

WITH new_lyra_asset AS (
    SELECT id, duration_ms
    FROM content.media_asset
    WHERE storage_location_code = 'r2-primary'
      AND storage_key = 'uploads/2026/07/20260724013554856-熟天琴的人类学.mp4'
      AND status = 'READY'
    ORDER BY id ASC
    LIMIT 1
),
stale_lyra_asset AS (
    SELECT id
    FROM content.media_asset
    WHERE storage_location_code = 'r2-primary'
      AND storage_key = 'uploads/2023/11/20231117232140194-Anthropology天琴的人类学-1.mp4'
)
UPDATE content.video_episode ve
SET video_asset_id = nla.id,
    duration_ms = nla.duration_ms,
    title = '熟肉正片',
    version = ve.version + 1
FROM new_lyra_asset nla, stale_lyra_asset sla
WHERE ve.article_id = 270
  AND ve.video_asset_id = sla.id;

UPDATE content.video_episode ve
SET title = '分镜花絮（WIP Rough Storyboard）',
    version = ve.version + 1
FROM content.media_asset ma
WHERE ve.article_id = 270
  AND ve.video_asset_id = ma.id
  AND ma.storage_key = 'uploads/2024/02/20240216193025204-Anthropology-Lyra-s-Song-WIP-Rough-Storyboard.mp4'
  AND ve.title = '【PMV】 天琴的人类学动画版（anthropology） 2';

WITH new_lyra_asset AS (
    SELECT id
    FROM content.media_asset
    WHERE storage_location_code = 'r2-primary'
      AND storage_key = 'uploads/2026/07/20260724013554856-熟天琴的人类学.mp4'
      AND status = 'READY'
    ORDER BY id ASC
    LIMIT 1
),
stale_lyra_asset AS (
    SELECT id
    FROM content.media_asset
    WHERE storage_location_code = 'r2-primary'
      AND storage_key = 'uploads/2023/11/20231117232140194-Anthropology天琴的人类学-1.mp4'
)
UPDATE content.article_download ad
SET asset_id = nla.id
FROM new_lyra_asset nla, stale_lyra_asset sla
WHERE ad.article_id = 270
  AND ad.asset_id = sla.id
  AND NOT EXISTS (
      SELECT 1 FROM content.article_download existing
      WHERE existing.article_id = 270 AND existing.asset_id = nla.id
  );

DELETE FROM content.article_download ad
USING content.media_asset sla
WHERE ad.article_id = 270
  AND ad.asset_id = sla.id
  AND sla.storage_location_code = 'r2-primary'
  AND sla.storage_key = 'uploads/2023/11/20231117232140194-Anthropology天琴的人类学-1.mp4';

WITH new_lyra_asset AS (
    SELECT id
    FROM content.media_asset
    WHERE storage_location_code = 'r2-primary'
      AND storage_key = 'uploads/2026/07/20260724013554856-熟天琴的人类学.mp4'
      AND status = 'READY'
    ORDER BY id ASC
    LIMIT 1
),
stale_lyra_asset AS (
    SELECT id
    FROM content.media_asset
    WHERE storage_location_code = 'r2-primary'
      AND storage_key = 'uploads/2023/11/20231117232140194-Anthropology天琴的人类学-1.mp4'
)
UPDATE content.article_asset aa
SET asset_id = nla.id
FROM new_lyra_asset nla, stale_lyra_asset sla
WHERE aa.article_id = 270
  AND aa.asset_id = sla.id;

-- ============================================================================
-- 3. article_id = 234：《基督山黛西-壹（A STORY TOLD ）》移除废弃 H.265 死链并顺移熟肉/生肉剧集
-- ============================================================================
DELETE FROM content.video_episode ve
USING content.media_asset ma
WHERE ve.article_id = 234
  AND ve.video_asset_id = ma.id
  AND ma.storage_location_code = 'r2-primary'
  AND ma.storage_key = 'uploads/2023/10/20231029112307479-_-The-Count-of-Monte-Cristo-musical1.h265.mp4';

UPDATE content.video_episode ve
SET "position" = 0,
    title = '熟肉版',
    version = ve.version + 1
FROM content.media_asset ma
WHERE ve.article_id = 234
  AND ve.video_asset_id = ma.id
  AND ma.storage_key = 'uploads/2023/10/20231030161955740-20231029205803344-_-The-Count-of-Monte-Cristo-musical1.h264.mp4'
  AND (ve."position" <> 0 OR ve.title = '基督山黛西-壹（A STORY TOLD ） 2');

UPDATE content.video_episode ve
SET "position" = 1,
    title = '生肉版',
    version = ve.version + 1
FROM content.media_asset ma
WHERE ve.article_id = 234
  AND ve.video_asset_id = ma.id
  AND ma.storage_key = 'uploads/2024/02/20240222171743138-基督山黛西1生肉.mp4'
  AND (ve."position" <> 1 OR ve.title = '基督山黛西-壹（A STORY TOLD ） 3');

DELETE FROM content.article_download ad
USING content.media_asset ma
WHERE ad.article_id = 234
  AND ad.asset_id = ma.id
  AND ma.storage_location_code = 'r2-primary'
  AND ma.storage_key = 'uploads/2023/10/20231029112307479-_-The-Count-of-Monte-Cristo-musical1.h265.mp4';

WITH ordered_downloads AS (
    SELECT id, (row_number() OVER (ORDER BY "position", id) - 1)::integer AS new_pos
    FROM content.article_download
    WHERE article_id = 234
)
UPDATE content.article_download ad
SET "position" = od.new_pos
FROM ordered_downloads od
WHERE ad.id = od.id
  AND ad."position" <> od.new_pos;

DELETE FROM content.article_asset aa
USING content.media_asset ma
WHERE aa.article_id = 234
  AND aa.asset_id = ma.id
  AND ma.storage_location_code = 'r2-primary'
  AND ma.storage_key = 'uploads/2023/10/20231029112307479-_-The-Count-of-Monte-Cristo-musical1.h265.mp4';

UPDATE content.article_asset aa
SET "position" = 0
FROM content.media_asset ma
WHERE aa.article_id = 234
  AND aa.asset_role = 'SOURCE'
  AND aa.asset_id = ma.id
  AND ma.storage_key = 'uploads/2023/10/20231030161955740-20231029205803344-_-The-Count-of-Monte-Cristo-musical1.h264.mp4'
  AND aa."position" <> 0;

UPDATE content.article_asset aa
SET "position" = 1
FROM content.media_asset ma
WHERE aa.article_id = 234
  AND aa.asset_role = 'SOURCE'
  AND aa.asset_id = ma.id
  AND ma.storage_key = 'uploads/2024/02/20240222171743138-基督山黛西1生肉.mp4'
  AND aa."position" <> 1;

-- ============================================================================
-- 4. article_id = 643：《【纪录片】最后一次Bronycon：对马圈的一次重新审视》移除初版死链并顺移熟肉/生肉与字幕
-- ============================================================================
UPDATE content.media_asset
SET byte_size = 316810,
    version = version + 1
WHERE storage_location_code = 'r2-primary'
  AND storage_key = 'uploads/2024/09/20240901142619638-【最终版】The-Last-Bronycon：-a-fandom-autopsy-4fVOF2PiHnc.ass'
  AND byte_size = 0;

UPDATE content.media_asset
SET byte_size = 326187,
    version = version + 1
WHERE storage_location_code = 'r2-primary'
  AND storage_key = 'uploads/2024/08/20240815212251795-【双语字幕】The-Last-Bronycon：-a-fandom-autopsy.ass'
  AND byte_size = 0;

DELETE FROM content.video_episode ve
USING content.media_asset ma
WHERE ve.article_id = 643
  AND ve.video_asset_id = ma.id
  AND ma.storage_location_code = 'r2-primary'
  AND ma.storage_key = 'uploads/2024/07/20240710124655442-The-Last-Bronycon：-a-fandom-autopsy-4fVOF2PiHnc.mp4';

UPDATE content.video_episode ve
SET "position" = 0,
    title = '熟肉版',
    version = ve.version + 1
FROM content.media_asset ma
WHERE ve.article_id = 643
  AND ve.video_asset_id = ma.id
  AND ma.storage_key = 'uploads/2024/09/20240901144529116-【最终版】The-Last-Bronycon：-a-fandom-autopsy-4fVOF2PiHnc.mp4'
  AND (ve."position" <> 0 OR ve.title = '【纪录片】最后一次Bronycon：对马圈的一次重新审视 2');

UPDATE content.video_episode ve
SET "position" = 1,
    version = ve.version + 1
FROM content.media_asset ma
WHERE ve.article_id = 643
  AND ve.video_asset_id = ma.id
  AND ma.storage_key = 'uploads/2024/07/20240711234904886-The-Last-Bronycon：-a-fandom-autopsy-4fVOF2PiHnc.mp4'
  AND ve."position" <> 1;

UPDATE content.video_subtitle vs
SET is_default = true
FROM content.video_episode ve, content.media_asset ma
WHERE vs.episode_id = ve.id
  AND ve.article_id = 643
  AND vs.asset_id = ma.id
  AND ma.storage_key = 'uploads/2024/09/20240901142619638-【最终版】The-Last-Bronycon：-a-fandom-autopsy-4fVOF2PiHnc.ass'
  AND vs.is_default = false;

DELETE FROM content.article_download ad
USING content.media_asset ma
WHERE ad.article_id = 643
  AND ad.asset_id = ma.id
  AND ma.storage_location_code = 'r2-primary'
  AND ma.storage_key IN (
      'uploads/2024/07/20240710124655442-The-Last-Bronycon：-a-fandom-autopsy-4fVOF2PiHnc.mp4',
      'uploads/2024/08/20240815212251795-【双语字幕】The-Last-Bronycon：-a-fandom-autopsy.ass'
  );

WITH ordered_downloads AS (
    SELECT id, (row_number() OVER (ORDER BY "position", id) - 1)::integer AS new_pos
    FROM content.article_download
    WHERE article_id = 643
)
UPDATE content.article_download ad
SET "position" = od.new_pos
FROM ordered_downloads od
WHERE ad.id = od.id
  AND ad."position" <> od.new_pos;

DELETE FROM content.article_asset aa
USING content.media_asset ma
WHERE aa.article_id = 643
  AND aa.asset_id = ma.id
  AND ma.storage_location_code = 'r2-primary'
  AND ma.storage_key IN (
      'uploads/2024/07/20240710124655442-The-Last-Bronycon：-a-fandom-autopsy-4fVOF2PiHnc.mp4',
      'uploads/2024/08/20240815212251795-【双语字幕】The-Last-Bronycon：-a-fandom-autopsy.ass'
  );

UPDATE content.article_asset aa
SET "position" = 0
FROM content.media_asset ma
WHERE aa.article_id = 643
  AND aa.asset_role = 'DOWNLOAD'
  AND aa.asset_id = ma.id
  AND ma.storage_key = 'uploads/2024/09/20240901142619638-【最终版】The-Last-Bronycon：-a-fandom-autopsy-4fVOF2PiHnc.ass'
  AND aa."position" <> 0;

UPDATE content.article_asset aa
SET "position" = 0
FROM content.media_asset ma
WHERE aa.article_id = 643
  AND aa.asset_role = 'SOURCE'
  AND aa.asset_id = ma.id
  AND ma.storage_key = 'uploads/2024/09/20240901144529116-【最终版】The-Last-Bronycon：-a-fandom-autopsy-4fVOF2PiHnc.mp4'
  AND aa."position" <> 0;

UPDATE content.article_asset aa
SET "position" = 1
FROM content.media_asset ma
WHERE aa.article_id = 643
  AND aa.asset_role = 'SOURCE'
  AND aa.asset_id = ma.id
  AND ma.storage_key = 'uploads/2024/07/20240711234904886-The-Last-Bronycon：-a-fandom-autopsy-4fVOF2PiHnc.mp4'
  AND aa."position" <> 1;

-- ============================================================================
-- 5. 将已解除全部引用且在对象存储中已不存在（404）的 3 条历史视频死链资产标记为 DELETED，
--    避免原作者个人媒体库中残留无法预览与使用的失效条目
-- ============================================================================
UPDATE content.media_asset ma
SET status = 'DELETED',
    version = ma.version + 1
WHERE ma.storage_location_code = 'r2-primary'
  AND ma.status <> 'DELETED'
  AND ma.storage_key IN (
      'uploads/2023/10/20231029112307479-_-The-Count-of-Monte-Cristo-musical1.h265.mp4',
      'uploads/2023/11/20231117232140194-Anthropology天琴的人类学-1.mp4',
      'uploads/2024/07/20240710124655442-The-Last-Bronycon：-a-fandom-autopsy-4fVOF2PiHnc.mp4'
  )
  AND NOT EXISTS (SELECT 1 FROM content.article_media am WHERE am.asset_id = ma.id)
  AND NOT EXISTS (SELECT 1 FROM content.article_revision_media arm WHERE arm.asset_id = ma.id)
  AND NOT EXISTS (SELECT 1 FROM content.site_media_reference smr WHERE smr.asset_id = ma.id)
  AND NOT EXISTS (SELECT 1 FROM commerce.product_description_image pdi WHERE pdi.asset_id = ma.id)
  AND NOT EXISTS (SELECT 1 FROM commerce.product_media_asset pma WHERE pma.asset_id = ma.id);
