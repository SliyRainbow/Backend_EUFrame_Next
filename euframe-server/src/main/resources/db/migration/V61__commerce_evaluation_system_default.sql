-- V61: 商品评价——系统默认好评。
--
-- 买家在评价期内没有评价时，由系统记一条「默认好评」（淘宝、京东都这样做；老站 zibll 的
-- is_auto 评价就是它，旧站 50 条评价里有 38 条）。它不是买家的意见，所以与买家写的评价分开标记：
--   · 没有文字、恒为 5 星、没有"匿名"之说——"默认好评"这个名字本身就定义了它的内容；
--   · 展示时不露作者：买家本人从没选择发布任何东西，露出名字等于替他公开"买过这件商品"；
--   · 商户无从回复它，它也不进商户的"待回复"。
--
-- 为什么是新的一列，而不是复用 order_line_id IS NULL（V60 用它表示"旧站导入"）：
-- 两件事互相独立——旧站导入的评价既有买家写的也有默认好评，
-- 日后本站自己记的默认好评又会挂着订单行。由别的列推不出来，就得落列。

ALTER TABLE commerce.product_evaluation
    ADD COLUMN is_system_default boolean NOT NULL DEFAULT false;

ALTER TABLE commerce.product_evaluation
    ADD CONSTRAINT ck_product_evaluation_system_default CHECK (
        NOT is_system_default OR (content IS NULL AND score = 5 AND NOT is_anonymous));

-- 店面列表把买家亲手写的评价排在默认好评前面（一件商品下几十条默认好评会把真评价挤到后面）。
-- 排序键因此变成 (is_system_default, created_at DESC, id DESC)，索引跟着换，仍以 product_id 打头兜住外键。
DROP INDEX commerce.idx_product_evaluation_product;
CREATE INDEX idx_product_evaluation_product
    ON commerce.product_evaluation (product_id, is_system_default, created_at DESC, id DESC);

COMMENT ON COLUMN commerce.product_evaluation.is_system_default IS
    'Recorded by the system when the buyer did not evaluate in time: no text, always 5 stars, author never shown publicly, not repliable.';
