-- V194: 为内容后台检索与审核队列补充部分索引。
--
-- 1. JdbcContentAdministrationAdapter.find 按标题关键字执行 ILIKE 子串检索（覆盖草稿、待审、已发布、已驳回等所有未删除作品），
--    既有 idx_article_title_trgm 仅覆盖 PUBLISHED + PUBLIC 作品，因此补充 deleted_at IS NULL 的活跃作品标题三元组索引。
-- 2. JdbcContentAdministrationAdapter.findReviewQueue 对待审首发作品按 updated_at, id 排序（可选按 article_type 过滤），
--    补充 status = 'IN_REVIEW' AND deleted_at IS NULL 的部分索引以配合 late-row lookup 分页。

CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE INDEX IF NOT EXISTS idx_article_active_title_trgm
    ON content.article USING gin (title public.gin_trgm_ops)
    WHERE deleted_at IS NULL;

CREATE INDEX IF NOT EXISTS idx_article_in_review_updated
    ON content.article (updated_at, id)
    WHERE status = 'IN_REVIEW' AND deleted_at IS NULL;

CREATE INDEX IF NOT EXISTS idx_article_type_in_review_updated
    ON content.article (article_type, updated_at, id)
    WHERE status = 'IN_REVIEW' AND deleted_at IS NULL;
