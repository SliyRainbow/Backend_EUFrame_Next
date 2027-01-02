-- 买家在结算时为每个商户订单填写的可选备注（下单后不可修改，上限 300 字符）。
ALTER TABLE commerce.shop_order
    ADD COLUMN buyer_note VARCHAR(300);
