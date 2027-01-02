-- V208: 为商品促销发现查询（ProductDiscountRepository.findPromoted）补充覆盖索引，
-- 支持按 (starts_at DESC, product_id DESC) 有序早停扫描并在索引层过滤 ends_at，避免全表扫描与排序。

CREATE INDEX IF NOT EXISTS idx_product_discount_active_window
    ON commerce.product_discount (starts_at DESC, product_id DESC)
    INCLUDE (ends_at);
