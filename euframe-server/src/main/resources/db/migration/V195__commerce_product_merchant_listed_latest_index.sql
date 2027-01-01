-- V195: 为店铺主页按最新上架分页补充商户维度部分索引。
--
-- JpaProductStorageAdapter.findListedCardsLatest 按动态谓词执行
-- WHERE p.status = 'LISTED' AND p.merchant_id = :merchantId ... ORDER BY p.listed_at DESC, p.id DESC LIMIT :limit OFFSET :offset；
-- 既有 V155 索引覆盖全局（idx_product_listed_latest）与分类（idx_product_category_listed_latest），
-- 本迁移补充商户维度部分索引以支持店铺货架早停索引扫描。

CREATE INDEX IF NOT EXISTS idx_product_merchant_listed_latest
    ON commerce.product (merchant_id, listed_at DESC, id DESC)
    WHERE status = 'LISTED';
