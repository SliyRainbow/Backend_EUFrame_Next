-- V84: 商户只卖实物；一家店只由店主一个账号管理。
--
-- 2026-09-30 的两项产品决定：
-- 1) 商户商城只卖实物。站内装扮（主题、头像框、头衔）以后由管理员在单独的系统商城里配置，
--    内容通行证在用户中心单独购买——它们都不是商户的商品，商品也就不再需要「形态」与「发放类型」。
--    V52/V53 为虚拟商品准备的列与约束随之删除：product.kind / fulfillment_type、
--    product_sku.fulfillment_payload、order_line.fulfillment_type / fulfillment_payload。
-- 2) 一家店只由店主账号管理，没有店员与角色分工。商户范围内的授权直接看 merchant.owner_user_id
--    （uk_merchant_owner 保证一人至多一家店），V51 的 commerce.merchant_member 删除。
--
-- 数据处理：
-- - 已有订单里有虚拟商品行就中止：成交快照不能静默丢掉，得先人工处理。
-- - 店主以外还有成员就中止：删表前得先确认那些人不再需要进商户后台。
-- - 没有成交过的虚拟商品直接删除，规格、图册、参数、收藏、购物车条目随外键级联删除。
-- - V52 播下的「站点装扮」分类只用来放虚拟商品：删完商品后已无商品、无子分类的，一并删除。

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM commerce.order_line WHERE fulfillment_type IS NOT NULL) THEN
        RAISE EXCEPTION 'V84: order lines of virtual products exist; handle them before dropping the fulfillment columns';
    END IF;
    IF EXISTS (
        SELECT 1
          FROM commerce.merchant_member member
          JOIN commerce.merchant merchant ON merchant.id = member.merchant_id
         WHERE member.user_id <> merchant.owner_user_id
    ) THEN
        RAISE EXCEPTION 'V84: merchant members other than shop owners exist; review them before dropping commerce.merchant_member';
    END IF;
END
$$;

DELETE FROM commerce.product WHERE kind = 'VIRTUAL';

DELETE FROM commerce.product_category category
 WHERE category.slug = 'decoration'
   AND NOT EXISTS (SELECT 1 FROM commerce.product product WHERE product.category_id = category.id)
   AND NOT EXISTS (SELECT 1 FROM commerce.product_category child WHERE child.parent_id = category.id);

ALTER TABLE commerce.product
    DROP CONSTRAINT ck_product_fulfillment,
    DROP CONSTRAINT ck_product_fulfillment_format,
    DROP CONSTRAINT ck_product_kind,
    DROP COLUMN fulfillment_type,
    DROP COLUMN kind;

ALTER TABLE commerce.product_sku
    DROP CONSTRAINT ck_product_sku_payload_object,
    DROP COLUMN fulfillment_payload;

ALTER TABLE commerce.order_line
    DROP CONSTRAINT ck_order_line_payload_object,
    DROP COLUMN fulfillment_type,
    DROP COLUMN fulfillment_payload;

DROP TABLE commerce.merchant_member;

COMMENT ON COLUMN commerce.product_sku.stock_quantity IS
    'NULL means unlimited. Only SKUs created before V84 can be NULL: merchants sell physical goods, so new and restocked SKUs carry a quantity.';
COMMENT ON TABLE commerce.order_line IS
    'Snapshot line: title and prices are frozen at checkout; product_id/sku_id are lineage refs only (SET NULL).';
COMMENT ON COLUMN commerce.shop_order.status IS
    'PENDING_PAYMENT -> PAID -> SHIPPED -> FULFILLED; PENDING_PAYMENT -> CANCELLED.';
COMMENT ON TABLE commerce.order_shipment IS
    'Delivery record of an order: receiver snapshot taken at checkout plus carrier/tracking filled at ship time. Every order has one, except orders placed before V57.';
