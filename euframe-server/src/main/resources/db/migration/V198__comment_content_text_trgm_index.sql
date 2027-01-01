-- V198: 为后台评论审核关键字检索补充 pg_trgm 三元组索引。
--
-- JdbcCommentModerationAdapter.find / count 按关键字执行
-- c.content_text ILIKE :keyword ESCAPE '\'，
-- interaction.comment(content_text) 缺乏三元组索引，补充 idx_comment_content_text_trgm。

CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE INDEX IF NOT EXISTS idx_comment_content_text_trgm
    ON interaction.comment USING gin (content_text public.gin_trgm_ops);
