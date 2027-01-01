-- V200: 账户订单历史排序索引与通行证购买关键词三元组索引。
--
-- 1. JdbcAccountRecordsReader.orders() 在 UNION ALL 的 commerce.shop_order 分支按
--    (buyer_user_id[, status], created_at DESC, id DESC) 做 LIMIT (:limit + :offset)
--    截断扫描，补充对应的复合 B-Tree 索引。
-- 2. identity.content_access_pass_purchase 关键词检索执行
--    LOWER(purchase_no) LIKE :pattern ESCAPE '\' 与 LOWER(plan_name) LIKE :pattern ESCAPE '\'，
--    在小写表达式上建立 gin_trgm_ops 索引，与 V182 的商城订单三元组索引约定保持一致。

CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE INDEX IF NOT EXISTS idx_shop_order_buyer_created
    ON commerce.shop_order (buyer_user_id, created_at DESC, id DESC);

CREATE INDEX IF NOT EXISTS idx_shop_order_buyer_status_created
    ON commerce.shop_order (buyer_user_id, status, created_at DESC, id DESC);

CREATE INDEX IF NOT EXISTS idx_content_pass_purchase_no_trgm
    ON identity.content_access_pass_purchase USING gin (LOWER(purchase_no) public.gin_trgm_ops);

CREATE INDEX IF NOT EXISTS idx_content_pass_purchase_plan_name_trgm
    ON identity.content_access_pass_purchase USING gin (LOWER(plan_name) public.gin_trgm_ops);
