-- V182: 买家订单关键词搜索的三元组索引。
--
-- ShopOrderRepository 与 JdbcAccountRecordsReader 按订单号、商品标题、SKU 名称与商户名
-- 做不区分大小写的子串匹配（LOWER(...) LIKE :pattern ESCAPE '!'）。
-- 在小写表达式上建立 gin_trgm_ops 索引，使子串检索可走索引而非全表/关联子查询顺序扫描。

CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE INDEX idx_shop_order_order_no_trgm
    ON commerce.shop_order USING gin (LOWER(order_no) public.gin_trgm_ops);

CREATE INDEX idx_order_line_product_title_trgm
    ON commerce.order_line USING gin (LOWER(product_title) public.gin_trgm_ops);

CREATE INDEX idx_order_line_sku_name_trgm
    ON commerce.order_line USING gin (LOWER(sku_name) public.gin_trgm_ops);

CREATE INDEX idx_merchant_display_name_trgm
    ON commerce.merchant USING gin (LOWER(display_name) public.gin_trgm_ops);
