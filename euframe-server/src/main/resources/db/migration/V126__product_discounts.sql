-- Generalize product discounts without duplicating the pricing or ownership model.
ALTER TABLE commerce.product_flash_sale RENAME TO product_discount;
ALTER TABLE commerce.product_discount RENAME CONSTRAINT product_flash_sale_pkey TO product_discount_pkey;
ALTER TABLE commerce.product_discount RENAME CONSTRAINT fk_product_flash_sale_product TO fk_product_discount_product;
ALTER TABLE commerce.product_discount RENAME CONSTRAINT ck_product_flash_sale_rate TO ck_product_discount_rate;
ALTER TABLE commerce.product_discount
    ADD COLUMN name varchar(60),
    ALTER COLUMN ends_at DROP NOT NULL,
    DROP CONSTRAINT ck_product_flash_sale_window,
    ADD CONSTRAINT ck_product_discount_name CHECK (name IS NULL OR length(btrim(name)) > 0),
    ADD CONSTRAINT ck_product_discount_window CHECK (
        ends_at IS NULL OR (ends_at > starts_at AND ends_at <= starts_at + interval '31 days')
    );
COMMENT ON TABLE commerce.product_discount IS
    'One discount per product. All SKU prices use discount_rate; no end time means an ongoing promotion.';
COMMENT ON COLUMN commerce.product_discount.name IS 'Optional promotion name shown to customers.';
COMMENT ON COLUMN commerce.product_discount.ends_at IS 'Exclusive end time; NULL means no scheduled end.';
