-- V199: 为媒体库文件名关键字检索与作品隔离上传会话检查补充部分索引。
--
-- 1. JdbcOwnedMediaAssetReader.fetchPage 按关键字执行
--    asset.original_filename ILIKE :keywordPattern ESCAPE '\'，
--    补充 content.media_asset(original_filename) 的 pg_trgm 部分 GIN 索引。
-- 2. JdbcOwnedMediaAssetReader AUTHOR_WORK_ISOLATION 执行
--    NOT EXISTS (SELECT 1 FROM content.media_upload_session mus
--                WHERE mus.owner_id = asset.owner_id AND mus.asset_id = asset.id AND mus.purpose <> 'WORK')，
--    补充 (owner_id, asset_id) 部分 B-Tree 索引。

CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE INDEX IF NOT EXISTS idx_media_asset_original_filename_trgm
    ON content.media_asset USING gin (original_filename public.gin_trgm_ops)
    WHERE original_filename IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_media_upload_session_owner_asset_non_work
    ON content.media_upload_session (owner_id, asset_id)
    WHERE asset_id IS NOT NULL AND purpose <> 'WORK';
