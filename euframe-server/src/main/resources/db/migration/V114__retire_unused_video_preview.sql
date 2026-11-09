-- The former per-episode preview flag never participated in playback authorization.
-- Playback visibility and explicit resource download permissions remain separate.
ALTER TABLE content.video_episode DROP COLUMN is_preview;

-- Invalidate cached article snapshots that contain the retired episode field.
UPDATE system.cache_revision SET revision = revision + 1
WHERE cache_name IN ('content-article', 'content-feed');
