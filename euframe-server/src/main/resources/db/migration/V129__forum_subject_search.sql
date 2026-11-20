-- 搜索只覆盖跨帖话题；帖子关联查询复用 V14 的 (tag_id, topic_id DESC) 索引。
CREATE INDEX idx_forum_subject_name_search ON forum.tag USING gin(name gin_trgm_ops) WHERE kind = 'TOPIC';
