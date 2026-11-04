-- V54: 商品规格图（commerce.product_sku.image_url）
--
-- 老站（zibll）的规格选项带图片（product_options[].opts[].image），买家选规格时看图选。
-- 新模型此前没有这一列，补上。
--
-- 只加列、不加 CHECK：URL 的合法性（长度、空白归一）在领域层校验，
-- 与 product.cover_url 同一套做法——数据库只管列宽，格式判断留给能给出可读业务错误的那层。

ALTER TABLE commerce.product_sku
    ADD COLUMN image_url varchar(500);

COMMENT ON COLUMN commerce.product_sku.image_url IS
    '规格图：买家选规格时展示的图。可空——单规格或纯文字规格不该被迫传图。';
