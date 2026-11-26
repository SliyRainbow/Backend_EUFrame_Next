-- 缺少稳定商品标识的历史图片无法证明是成交快照；原值先归档，避免不可逆丢失。
-- 仅处理 V130 执行前已存在的订单。新订单商品删除后的真实快照不属于本次回填核对范围。
CREATE TABLE commerce.order_line_image_review (
    order_line_id bigint PRIMARY KEY REFERENCES commerce.order_line(id) ON DELETE CASCADE,
    previous_url varchar(500) NOT NULL,
    recorded_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_order_line_image_review_url CHECK (length(btrim(previous_url)) > 0)
);

COMMENT ON TABLE commerce.order_line_image_review IS
    'Original images on legacy order lines without stable product identity; retained for evidence-based reconciliation.';

CREATE TRIGGER trg_site_media_reference
    AFTER INSERT OR DELETE OR UPDATE OF previous_url ON commerce.order_line_image_review
    FOR EACH ROW EXECUTE FUNCTION content.sync_site_media_reference('order_line_id', 'previous_url');

INSERT INTO commerce.order_line_image_review(order_line_id, previous_url)
SELECT line.id, line.image_url
FROM commerce.order_line line JOIN commerce.shop_order ord ON ord.id = line.order_id
WHERE line.product_id IS NULL AND line.sku_id IS NULL AND line.image_url IS NOT NULL
  AND ord.created_at <= (SELECT installed_on FROM public.flyway_schema_history WHERE version = '130' AND success);

UPDATE commerce.order_line line
SET image_url = NULL
FROM commerce.order_line_image_review review
WHERE line.id = review.order_line_id AND line.image_url = review.previous_url;
