-- V183: 内容作品标签关键词子串检索的三元组索引。
--
-- JdbcContentSearchReader.findByAuthor / findFavorites 与 SearchKeywordPlan 在按关键词检索作品时
-- 会对 content.tag.name 执行不区分大小写的子串匹配（t.name ILIKE :pattern ESCAPE '\'）。
-- 建立与 forum.tag（idx_forum_tag_name_trgm）一致的 gin_trgm_ops 索引，避免标签表全表顺序扫描。

CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE INDEX idx_content_tag_name_trgm
    ON content.tag USING gin (name public.gin_trgm_ops);
