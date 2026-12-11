-- =============================================================================
-- V146: 清理内容主表与修订稿快照中未使用的冗余 slug 字段
--
-- 背景与设计说明：
--   全站五类创作作品（视频、音乐、小说、图集、游戏）统一采用数字雪花/自增 ID 路由
--   （如 /game/:id、/music/:id），从未在投稿端录入或在前台路由中消费 content.article.slug。
--   本迁移移除 content.article 表的 slug 列及唯一索引 uk_article_slug_active，并幂等清理
--   历史修订稿 JSONB 快照中的同名冗余键（注：文档中心、论坛版块与商城分类的 slug 属于活跃
--   路由标识，不在清理范围内）。
-- =============================================================================

DROP INDEX IF EXISTS content.uk_article_slug_active;

ALTER TABLE content.article
    DROP COLUMN IF EXISTS slug;

UPDATE content.article_revision
SET content = content - 'slug'
WHERE content ? 'slug';
