CREATE INDEX idx_media_asset_owner_kind_ready_created
    ON content.media_asset (owner_id, media_kind, created_at DESC, id DESC)
    WHERE status = 'READY';
