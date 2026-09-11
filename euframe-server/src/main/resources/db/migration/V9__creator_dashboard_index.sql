CREATE INDEX idx_article_author_status_updated
    ON content.article (author_id, status, updated_at DESC, id DESC)
    WHERE deleted_at IS NULL;
