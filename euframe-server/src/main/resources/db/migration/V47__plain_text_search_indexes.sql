ALTER TABLE content.article ADD COLUMN search_text text NOT NULL DEFAULT '';
COMMENT ON COLUMN content.article.search_text IS 'Rebuildable title/summary/plain HTML text projection; updated atomically by article writers.';

ALTER TABLE content.article DROP COLUMN search_vector;
ALTER TABLE content.article ADD COLUMN search_vector tsvector
    GENERATED ALWAYS AS (to_tsvector('simple'::regconfig, search_text)) STORED;
CREATE INDEX idx_article_search_vector ON content.article USING gin(search_vector)
    WHERE status='PUBLISHED' AND visibility='PUBLIC' AND deleted_at IS NULL;
CREATE INDEX idx_article_search_text_trgm ON content.article USING gin(search_text public.gin_trgm_ops)
    WHERE status='PUBLISHED' AND visibility='PUBLIC' AND deleted_at IS NULL;
CREATE INDEX idx_topic_title_trgm ON forum.topic USING gin(title public.gin_trgm_ops) WHERE status='PUBLISHED';
CREATE INDEX idx_topic_search_text_trgm ON forum.topic USING gin(search_text public.gin_trgm_ops) WHERE status='PUBLISHED';
