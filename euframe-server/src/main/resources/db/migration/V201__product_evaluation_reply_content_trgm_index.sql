-- V201: 为商品评价后台审核关键词检索补充 reply_content 部分 GIN 三元组索引。
--
-- JpaProductEvaluationStorageAdapter.findForModeration() 按关键字执行
-- (content IS NOT NULL AND LOWER(content) LIKE :pattern ESCAPE '\')
-- OR (reply_content IS NOT NULL AND LOWER(reply_content) LIKE :pattern ESCAPE '\')。
-- V165 已为 content 建立 idx_product_evaluation_content_trgm，此处为 reply_content
-- 建立对称的部分 GIN 三元组索引，使 PostgreSQL 可规划 BitmapOr 联合扫描。

CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE INDEX IF NOT EXISTS idx_product_evaluation_reply_content_trgm
    ON commerce.product_evaluation USING gin (lower(reply_content::text) public.gin_trgm_ops)
    WHERE reply_content IS NOT NULL;
