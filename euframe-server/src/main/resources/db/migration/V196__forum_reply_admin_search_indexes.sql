-- V196: 为论坛回复管理巡检检索补充 pg_trgm 三元组索引。
--
-- JdbcForumReplyAdapter.pageForAdmin / countForAdmin 按关键字执行
-- (r.content_html ILIKE :keyword ESCAPE '\' OR t.title ILIKE :keyword ESCAPE '\')，
-- 覆盖非草稿帖子（PUBLISHED / PENDING / REJECTED / DELETED，含锁定帖）及其下所有回复：
-- 1. forum.reply(content_html) 缺乏三元组索引，补充 idx_forum_reply_content_html_trgm。
-- 2. 既有 idx_topic_title_trgm 仅覆盖 status = 'PUBLISHED'，无法服务非草稿的待审/驳回/已删帖回复检索，
--    补充 status <> 'DRAFT' 的 idx_forum_topic_non_draft_title_trgm。

CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE INDEX IF NOT EXISTS idx_forum_reply_content_html_trgm
    ON forum.reply USING gin (content_html public.gin_trgm_ops);

CREATE INDEX IF NOT EXISTS idx_forum_topic_non_draft_title_trgm
    ON forum.topic USING gin (title public.gin_trgm_ops)
    WHERE status <> 'DRAFT';
