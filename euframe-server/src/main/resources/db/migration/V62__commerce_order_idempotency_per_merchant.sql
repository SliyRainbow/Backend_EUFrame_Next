-- V62: 结算幂等键按"一次结算"而不是"一张订单"唯一。
--
-- 一次购物车结算会按商户拆成多张订单，这几张单带着同一个幂等键（它标识的是那一次结算）。
-- V53 的唯一索引是 (buyer_user_id, idempotency_key)，于是跨两家店的结算在写第二张单时必然撞键，
-- 整笔结算回滚——买家看到的是"下单失败"，而且换哪种支付方式重试都一样。
-- （单测用的是内存存储，没有这条约束，所以一直没暴露。）
--
-- 正确的粒度是 (买家, 幂等键, 商户)：同一次结算里每家店至多一张单；
-- 重试时按 (买家, 幂等键) 查回这一整批。新索引仍以 (buyer_user_id, idempotency_key) 打头，
-- 回放查询照样走它。
DROP INDEX commerce.uk_shop_order_idempotency;
CREATE UNIQUE INDEX uk_shop_order_idempotency
    ON commerce.shop_order (buyer_user_id, idempotency_key, merchant_id)
    WHERE idempotency_key IS NOT NULL;

COMMENT ON COLUMN commerce.shop_order.idempotency_key IS
    'Identifies one checkout. A multi-merchant checkout shares the key across its orders; unique per (buyer, key, merchant).';
