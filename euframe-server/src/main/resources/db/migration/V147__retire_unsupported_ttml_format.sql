-- =============================================================================
-- V147: 退役未实现的 TTML 字幕与歌词格式定义
--
-- 背景与设计说明：
--   前台视频播放器（Artplayer）与音乐歌词面板仅解析 VTT / SRT / ASS / SSA 字幕及
--   LRC / PLAIN 歌词，未引入 TTML XML 解析器，线上与迁移库中亦无任何 TTML 历史资产。
--   为保持 UploadCategory 作为服务端唯一上传格式能力边界、交由后台黑白名单专注管控
--   运营放行策略，本迁移移除音乐歌词与视频字幕表的 TTML CHECK 枚举值，并幂等剔除
--   潜在历史 upload_policy 配置中的 ttml 扩展名项。
-- =============================================================================

DELETE FROM content.music_lyrics
WHERE lyrics_format = 'TTML';

DELETE FROM content.video_subtitle
WHERE subtitle_format = 'TTML';

UPDATE system.configuration
SET config_value = jsonb_set(
        config_value::jsonb,
        '{extensions}',
        COALESCE(
            (
                SELECT jsonb_agg(elem)
                FROM jsonb_array_elements(config_value::jsonb -> 'extensions') AS elem
                WHERE jsonb_typeof(elem) <> 'string'
                   OR lower(trim(leading '.' from (elem #>> '{}'))) <> 'ttml'
            ),
            '[]'::jsonb
        )
    )::text
WHERE config_key = 'upload_policy'
  AND config_value IS NOT NULL
  AND jsonb_typeof(config_value::jsonb -> 'extensions') = 'array'
  AND EXISTS (
      SELECT 1
      FROM jsonb_array_elements(config_value::jsonb -> 'extensions') AS elem
      WHERE jsonb_typeof(elem) = 'string'
        AND lower(trim(leading '.' from (elem #>> '{}'))) = 'ttml'
  );

ALTER TABLE content.music_lyrics
    DROP CONSTRAINT IF EXISTS ck_music_lyrics_format,
    ADD CONSTRAINT ck_music_lyrics_format CHECK (lyrics_format IN ('PLAIN', 'LRC'));

ALTER TABLE content.video_subtitle
    DROP CONSTRAINT IF EXISTS ck_video_subtitle_format,
    ADD CONSTRAINT ck_video_subtitle_format CHECK (subtitle_format IN ('VTT', 'SRT', 'ASS', 'SSA'));
