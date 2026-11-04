-- Retained subtitle IDs may exchange language/source keys in one article edit.
-- Validate the final set without deleting rows and cascading away their credits.
-- Default-language partial uniqueness remains immediate; the writer releases
-- the old default flags before assigning the requested defaults.
ALTER TABLE content.video_subtitle
    DROP CONSTRAINT uk_video_subtitle_language_asset,
    ADD CONSTRAINT uk_video_subtitle_language_asset
        UNIQUE (episode_id, language_tag, asset_id) DEFERRABLE INITIALLY IMMEDIATE;
