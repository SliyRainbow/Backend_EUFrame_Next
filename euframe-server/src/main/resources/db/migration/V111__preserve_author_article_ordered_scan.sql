-- IS NULL is an index condition, but PostgreSQL 17 does not treat it as an
-- equality pathkey when proving ORDER BY on the following columns. Keeping
-- deleted_at between author_id and created_at forces a separate sort.
-- Cover all author references while retaining the ordered pagination prefix;
-- soft deletion remains a residual filter, without another redundant index.
DROP INDEX content.idx_article_author_latest;
CREATE INDEX idx_article_author_latest ON content.article (author_id,created_at DESC,id DESC);
