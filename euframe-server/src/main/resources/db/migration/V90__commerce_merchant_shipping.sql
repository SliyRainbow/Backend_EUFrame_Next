-- V90: 按店运费。
--
-- 运费由各店自己设（V89 之前全站一个「默认运费」的设置项从没生效过，已从设置里删掉）：一张订单收一份，
-- 现金与积分各一个价——规格可以只收现金、只收积分或两样都收，现金与积分不能混着付，积分付的单运费只能是积分。
-- 商品金额（不含运费）达到门槛就包邮；没设过运费的店一律包邮（上线前的行为）。
--
-- 1) commerce.merchant_shipping_policy：一家店一份（店铺 id 作主键），没有这一行就是包邮。
-- 2) shop_order.shipping_amount / shipping_points：开单那一刻算定的运费，已含在 total_amount / total_points 里。
--    店铺事后改运费不影响已下的单；退款整单原路退，运费一起退。旧单回填 0（当时没有运费）。

CREATE TABLE commerce.merchant_shipping_policy (
    merchant_id bigint PRIMARY KEY,
    -- 现金付的单收多少元、积分付的单收多少积分
    fee_amount numeric(19, 2) NOT NULL DEFAULT 0,
    fee_points bigint NOT NULL DEFAULT 0,
    -- 商品金额满多少包邮；NULL 为不包邮
    free_over_amount numeric(19, 2),
    free_over_points bigint,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    version bigint NOT NULL DEFAULT 0,
    CONSTRAINT fk_merchant_shipping_policy_merchant FOREIGN KEY (merchant_id)
        REFERENCES commerce.merchant (id) ON DELETE CASCADE,
    CONSTRAINT ck_merchant_shipping_policy_fee CHECK (
        fee_amount >= 0 AND fee_amount <= 999.99 AND fee_points >= 0 AND fee_points <= 1000000),
    CONSTRAINT ck_merchant_shipping_policy_free CHECK (
        (free_over_amount IS NULL OR free_over_amount > 0) AND (free_over_points IS NULL OR free_over_points > 0))
);
COMMENT ON TABLE commerce.merchant_shipping_policy IS
    'Per-shop shipping fee, one charge per order: in money for orders paid in money, in points for orders paid in points.';

ALTER TABLE commerce.shop_order
    ADD COLUMN shipping_amount numeric(19, 2) NOT NULL DEFAULT 0,
    ADD COLUMN shipping_points bigint NOT NULL DEFAULT 0;

-- 运费是总额的一部分：不为负，也不超过总额
ALTER TABLE commerce.shop_order
    ADD CONSTRAINT ck_shop_order_shipping CHECK (
        shipping_amount >= 0 AND shipping_points >= 0
        AND shipping_amount <= total_amount AND shipping_points <= total_points);
