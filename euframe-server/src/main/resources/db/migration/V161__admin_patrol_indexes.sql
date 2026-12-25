-- V161: composite indexes for backoffice global patrol, moderation queues, and storage usage checks.

-- Forum topic admin queue & directory pagination (status filter + latest timeline)
CREATE INDEX IF NOT EXISTS idx_forum_topic_admin_status_latest
    ON forum.topic (status, created_at DESC, id DESC);

CREATE INDEX IF NOT EXISTS idx_forum_topic_admin_latest
    ON forum.topic (created_at DESC, id DESC)
    WHERE status <> 'DRAFT';

-- Content article admin directory pagination (all non-deleted works & per-channel patrol)
CREATE INDEX IF NOT EXISTS idx_article_admin_latest
    ON content.article (created_at DESC, id DESC)
    WHERE deleted_at IS NULL;

CREATE INDEX IF NOT EXISTS idx_article_admin_type_latest
    ON content.article (article_type, created_at DESC, id DESC)
    WHERE deleted_at IS NULL;

-- Commerce product evaluation global moderation timeline
CREATE INDEX IF NOT EXISTS idx_product_evaluation_admin_latest
    ON commerce.product_evaluation (created_at DESC, id DESC);

-- Interaction comment status patrol (supports DELETED / VISIBLE / PENDING tabs uniformly)
CREATE INDEX IF NOT EXISTS idx_comment_admin_status_latest
    ON interaction.comment (status, created_at DESC, id DESC);

-- Storage location reference checks in system storage administration
CREATE INDEX IF NOT EXISTS idx_media_upload_session_storage_location
    ON content.media_upload_session (storage_location_code);

CREATE INDEX IF NOT EXISTS idx_media_asset_storage_location
    ON content.media_asset (storage_location_code);
