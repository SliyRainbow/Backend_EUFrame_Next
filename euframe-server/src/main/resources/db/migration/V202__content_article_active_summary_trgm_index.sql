-- V202: 为创作者工作台作品关键词检索补充 summary 部分 GIN 三元组索引。
--
-- JdbcCreatorDashboardReader.works 按关键字对标题与简介执行 ILIKE 子串检索
-- (a.title ILIKE :keywordPattern ESCAPE '\' OR a.summary ILIKE :keywordPattern ESCAPE '\')。
-- V194 已为活跃作品建立 idx_article_active_title_trgm，此处为 summary 补充对称的部分 GIN 三元组索引，
-- 使 PostgreSQL 可配合 BitmapOr 联合扫描。

CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE INDEX IF NOT EXISTS idx_article_active_summary_trgm
    ON content.article USING gin (summary public.gin_trgm_ops)
    WHERE deleted_at IS NULL AND summary IS NOT NULL;
