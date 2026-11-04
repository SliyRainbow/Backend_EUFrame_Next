-- V85: 支付加固（2026-09-30 支付安全审计）。
--
-- 1) 支付尝试加两个状态：CLOSED（没收到钱，不再主动核对——订单已付清/已取消，或链接开得太多被挤掉）与
--    UNAPPLIED（钱到了，但那时订单已不能再付：款项未入账、必须退回）；去掉从未写过的 FAILED。
--    此前订单用积分/余额付清或取消之后，名下的尝试仍是 CREATED，买家在旧支付页付的钱会被当成第二次结算，
--    撞上 uk_payment_attempt_order_paid（一单至多一笔结清订单的支付）后整笔落账失败，通道一遍遍重发通知，
--    这笔真实到账的钱却一直记不下来。现在这笔钱记成 UNAPPLIED。
--    收到钱的两种终态都必须带收款时间与渠道流水号，退款要凭流水号。
--    同一张单仍可以有几笔 CREATED：每次发起支付换一个单号（易支付同一个 out_trade_no 只收一次下单），
--    先收到钱的那笔结清订单，其余随即关闭。
-- 2) 订单记下是用什么付清的（payment_method）：退款要原路退回——积分退积分、余额退余额、现金走通道。
-- 3) 价格必须大于 0（0 元单无法支付），同一规格一次最多买 999 件，购物车用同一个上限。
-- 4) 充值单去掉从未写过的 FAILED 状态。
--
-- 数据整理先于新约束，全部依据库里已有的事实，不猜：
-- a) 订单其实是用积分/余额付清的（钱包里有这张单的扣款流水），或订单已取消，
--    它名下的 PAID 尝试就没有结清订单——那是多收的钱，改记为 UNAPPLIED。
-- b) 订单已不再待付，名下仍是 CREATED 的尝试：关闭。
-- c) payment_method 回填：有 PAID 尝试的是 CASH；否则取钱包里这张单的扣款流水的资产类型。
--    仍有已付订单说不清怎么付的，就中止迁移。

-- 旧约束（只认 CREATED/PAID/FAILED、只有 PAID 带收款时间）挡着数据整理，先摘掉，整理完再按新语义加回。
ALTER TABLE commerce.payment_attempt
    DROP CONSTRAINT ck_payment_attempt_status,
    DROP CONSTRAINT ck_payment_attempt_paid;

UPDATE commerce.payment_attempt attempt
   SET status = 'UNAPPLIED'
 WHERE attempt.status = 'PAID'
   AND EXISTS (
       SELECT 1
         FROM commerce.shop_order o
        WHERE o.id = attempt.order_id
          AND (o.status = 'CANCELLED'
               OR EXISTS (SELECT 1
                            FROM ledger.wallet_entry entry
                           WHERE entry.user_id = o.buyer_user_id
                             AND entry.business_type = 'ORDER_PAYMENT'
                             AND entry.business_key = o.order_no)));

UPDATE commerce.payment_attempt attempt
   SET status = 'CLOSED'
 WHERE attempt.status = 'CREATED'
   AND EXISTS (SELECT 1 FROM commerce.shop_order o
                WHERE o.id = attempt.order_id AND o.status <> 'PENDING_PAYMENT');

ALTER TABLE commerce.payment_attempt
    ADD CONSTRAINT ck_payment_attempt_status CHECK (status IN ('CREATED', 'PAID', 'CLOSED', 'UNAPPLIED')),
    -- 收到钱（PAID、UNAPPLIED）与「有收款时间、有渠道流水号」同生共死
    ADD CONSTRAINT ck_payment_attempt_paid CHECK ((status IN ('PAID', 'UNAPPLIED')) = (paid_at IS NOT NULL)),
    ADD CONSTRAINT ck_payment_attempt_trade_no CHECK (
        (status IN ('PAID', 'UNAPPLIED')) = (channel_trade_no IS NOT NULL));

COMMENT ON TABLE commerce.payment_attempt IS
    'Cash payment attempt, one channel order (out_trade_no) per initiation. Per order at most one PAID attempt; UNAPPLIED keeps money that arrived after the order could no longer be paid, which must be refunded.';
COMMENT ON COLUMN commerce.payment_attempt.status IS
    'CREATED -> PAID (settled the order) | UNAPPLIED (money received but the order was no longer payable: refund) | CLOSED (no longer checked; a late payment still settles a pending order, otherwise it turns UNAPPLIED).';
COMMENT ON COLUMN commerce.payment_attempt.paid_at IS
    'When the channel received the money, for both PAID and UNAPPLIED.';

ALTER TABLE commerce.shop_order ADD COLUMN payment_method varchar(16);

UPDATE commerce.shop_order o
   SET payment_method = 'CASH'
 WHERE o.paid_at IS NOT NULL
   AND EXISTS (SELECT 1 FROM commerce.payment_attempt attempt
                WHERE attempt.order_id = o.id AND attempt.status = 'PAID');

UPDATE commerce.shop_order o
   SET payment_method = entry.asset_type
  FROM ledger.wallet_entry entry
 WHERE o.paid_at IS NOT NULL
   AND o.payment_method IS NULL
   AND entry.user_id = o.buyer_user_id
   AND entry.business_type = 'ORDER_PAYMENT'
   AND entry.business_key = o.order_no;

DO $$
BEGIN
    IF EXISTS (
        SELECT 1
          FROM commerce.shop_order o
          JOIN ledger.wallet_entry entry
            ON entry.user_id = o.buyer_user_id
           AND entry.business_type = 'ORDER_PAYMENT'
           AND entry.business_key = o.order_no
         GROUP BY o.id
        HAVING count(*) > 1
    ) THEN
        RAISE EXCEPTION 'V85: some orders were debited from more than one wallet asset; resolve them manually';
    END IF;
    IF EXISTS (SELECT 1 FROM commerce.shop_order WHERE paid_at IS NOT NULL AND payment_method IS NULL) THEN
        RAISE EXCEPTION 'V85: cannot tell how some paid orders were paid; backfill shop_order.payment_method manually';
    END IF;
END
$$;

ALTER TABLE commerce.shop_order
    ADD CONSTRAINT ck_shop_order_payment_method CHECK (
        payment_method IS NULL OR payment_method IN ('POINTS', 'BALANCE', 'CASH')),
    -- 付清与「记下怎么付清的」同生共死
    ADD CONSTRAINT ck_shop_order_paid_method CHECK ((paid_at IS NOT NULL) = (payment_method IS NOT NULL));

COMMENT ON COLUMN commerce.shop_order.payment_method IS
    'How the order was paid: POINTS, BALANCE or CASH (payment channel). Set together with paid_at; refunds go back the same way.';

UPDATE commerce.cart_item SET quantity = 999 WHERE quantity > 999;

ALTER TABLE commerce.cart_item
    DROP CONSTRAINT ck_cart_item_quantity,
    ADD CONSTRAINT ck_cart_item_quantity CHECK (quantity BETWEEN 1 AND 999);

ALTER TABLE commerce.order_line
    DROP CONSTRAINT ck_order_line_quantity,
    DROP CONSTRAINT ck_order_line_price_amount,
    DROP CONSTRAINT ck_order_line_price_points,
    ADD CONSTRAINT ck_order_line_quantity CHECK (quantity BETWEEN 1 AND 999),
    ADD CONSTRAINT ck_order_line_price_amount CHECK (unit_price_amount IS NULL OR unit_price_amount > 0),
    ADD CONSTRAINT ck_order_line_price_points CHECK (unit_price_points IS NULL OR unit_price_points > 0);

ALTER TABLE commerce.product_sku
    DROP CONSTRAINT ck_product_sku_amount,
    DROP CONSTRAINT ck_product_sku_points,
    ADD CONSTRAINT ck_product_sku_amount CHECK (price_amount IS NULL OR price_amount > 0),
    ADD CONSTRAINT ck_product_sku_points CHECK (price_points IS NULL OR price_points > 0);

ALTER TABLE commerce.wallet_recharge
    DROP CONSTRAINT ck_wallet_recharge_status,
    ADD CONSTRAINT ck_wallet_recharge_status CHECK (status IN ('CREATED', 'PAID'));
