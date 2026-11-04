-- V91: 促销——限时折扣与满减。
--
-- 与运费（V90）接在同一段定价上：结算报价与下单走同一段代码，店面、购物车显示的就是下单时收的。
--
-- 1) commerce.product_flash_sale：商品的限时折扣，一件商品至多一个（商品 id 作主键）。在 [starts_at, ends_at) 之内，
--    这件商品所有规格的现金价与积分价都打 discount_rate 折（四舍五入，至少 0.01 元 / 1 积分），折前价成为划线价。
--    订单行快照的就是折后单价，所以折扣结束、被删都不影响已下的单。一次最长 31 天：长期降价请直接改价。
-- 2) commerce.spend_discount + spend_discount_tier：店铺满减，一家店至多一份、几档「满 X 元减 Y 元」，
--    取够得着的最高一档；可设活动起止（都空为长期）。只减现金——积分付的单不减（现金与积分不能混付）。
--    档位越高减得越多、每档减的少于门槛由应用层校验；数据库兜住「减的少于门槛」。
-- 3) shop_order.discount_amount：开单时算定的满减。应付现金 = 商品 − 满减 + 运费；包邮门槛按减过之后的商品金额判断。
--    结算抽成按「成交额 − 运费」，成交额已是减过之后的，满减由店铺承担。

CREATE TABLE commerce.product_flash_sale (
    product_id bigint PRIMARY KEY,
    -- 0.85 即 8.5 折
    discount_rate numeric(3, 2) NOT NULL,
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    version bigint NOT NULL DEFAULT 0,
    CONSTRAINT fk_product_flash_sale_product FOREIGN KEY (product_id)
        REFERENCES commerce.product (id) ON DELETE CASCADE,
    CONSTRAINT ck_product_flash_sale_rate CHECK (discount_rate >= 0.10 AND discount_rate <= 0.99),
    CONSTRAINT ck_product_flash_sale_window CHECK (ends_at > starts_at AND ends_at <= starts_at + interval '31 days')
);
COMMENT ON TABLE commerce.product_flash_sale IS
    'Time-limited discount of a product: every SKU price is multiplied by discount_rate between starts_at and ends_at.';

CREATE TABLE commerce.spend_discount (
    merchant_id bigint PRIMARY KEY,
    -- 活动起止；都为空是长期有效
    starts_at timestamptz,
    ends_at timestamptz,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    version bigint NOT NULL DEFAULT 0,
    CONSTRAINT fk_spend_discount_merchant FOREIGN KEY (merchant_id)
        REFERENCES commerce.merchant (id) ON DELETE CASCADE,
    CONSTRAINT ck_spend_discount_window CHECK (starts_at IS NULL OR ends_at IS NULL OR ends_at > starts_at)
);

CREATE TABLE commerce.spend_discount_tier (
    merchant_id bigint NOT NULL,
    threshold_amount numeric(19, 2) NOT NULL,
    discount_amount numeric(19, 2) NOT NULL,
    -- 同一门槛只能有一档；主键以店铺打头，同时满足「外键要有以其列打头的索引」
    PRIMARY KEY (merchant_id, threshold_amount),
    CONSTRAINT fk_spend_discount_tier_discount FOREIGN KEY (merchant_id)
        REFERENCES commerce.spend_discount (merchant_id) ON DELETE CASCADE,
    CONSTRAINT ck_spend_discount_tier_amount CHECK (
        threshold_amount > 0 AND discount_amount > 0 AND discount_amount < threshold_amount)
);
COMMENT ON TABLE commerce.spend_discount_tier IS
    'Spend-and-save tiers of a shop: an order whose goods reach threshold_amount gets discount_amount off (money only).';

ALTER TABLE commerce.shop_order ADD COLUMN discount_amount numeric(19, 2) NOT NULL DEFAULT 0;
ALTER TABLE commerce.shop_order ADD CONSTRAINT ck_shop_order_discount CHECK (discount_amount >= 0);
