-- V130: 订单行成交缩略图快照与商品主图/规格图媒体资产引用表。
--
-- 1. commerce.order_line 新增 image_url 快照列，记录下单时刻所购规格图或商品封面图，
--    保障商品后续改图、下架或物理删除后历史订单仍具备完整展示信息，并回填存量订单行。
-- 2. 为 commerce.order_line(image_url) 注册站内媒体引用同步触发器，防止历史订单快照引用的媒体资产被误删。
-- 3. 新增 commerce.product_media_asset 关联表，登记商品封面、图册及规格图所引用的站内媒体资产，
--    使商户从个人媒体库选入的非公开图片在商品在售且店铺正常营业期间可向买家内联交付。

ALTER TABLE commerce.order_line
    ADD COLUMN image_url varchar(500),
    ADD CONSTRAINT ck_order_line_image_url CHECK (
        image_url IS NULL OR length(btrim(image_url)) > 0
    );

COMMENT ON COLUMN commerce.order_line.image_url IS
    'Checkout snapshot of the purchased SKU image or product cover image URL.';

UPDATE commerce.order_line ol
SET image_url = resolved.url
FROM (
    SELECT l.id AS line_id,
           COALESCE(
               NULLIF(btrim(s.image_url), ''),
               NULLIF(btrim(s_legacy.image_url), ''),
               NULLIF(btrim(COALESCE(p.cover_url, p_legacy.cover_url)), ''),
               (SELECT NULLIF(btrim(pi.image_url), '')
                FROM commerce.product_image pi
                WHERE pi.product_id = COALESCE(p.id, p_legacy.id)
                ORDER BY pi.sort_order ASC, pi.id ASC
                LIMIT 1)
           ) AS url
    FROM commerce.order_line l
    JOIN commerce.shop_order o ON o.id = l.order_id
    LEFT JOIN commerce.product_sku s ON s.id = l.sku_id
    LEFT JOIN commerce.product p ON p.id = COALESCE(l.product_id, s.product_id)
    LEFT JOIN LATERAL (
        SELECT pr.id, pr.cover_url
        FROM commerce.product pr
        WHERE l.product_id IS NULL
          AND l.sku_id IS NULL
          AND btrim(pr.title) = btrim(l.product_title)
        ORDER BY (pr.merchant_id = o.merchant_id) DESC, pr.id ASC
        LIMIT 1
    ) p_legacy ON true
    LEFT JOIN LATERAL (
        SELECT ps.image_url
        FROM commerce.product_sku ps
        WHERE ps.product_id = p_legacy.id
          AND btrim(ps.display_name) = btrim(l.sku_name)
          AND NULLIF(btrim(ps.image_url), '') IS NOT NULL
        ORDER BY ps.position ASC, ps.id ASC
        LIMIT 1
    ) s_legacy ON true
    WHERE l.image_url IS NULL
) resolved
WHERE ol.id = resolved.line_id
  AND resolved.url IS NOT NULL;

CREATE TRIGGER trg_site_media_reference
    AFTER INSERT OR DELETE OR UPDATE OF image_url ON commerce.order_line
    FOR EACH ROW EXECUTE FUNCTION content.sync_site_media_reference('id', 'image_url');

INSERT INTO content.site_media_reference (source_kind, source_id, asset_id)
SELECT 'commerce.order_line',
       source.id::text,
       ids.asset_id
FROM commerce.order_line source,
     LATERAL content.site_media_asset_ids(jsonb_build_object('image_url', source.image_url)::text) ids
     JOIN content.media_asset asset ON asset.id = ids.asset_id
WHERE source.image_url IS NOT NULL
  AND asset.status <> 'DELETED'
ORDER BY ids.asset_id
ON CONFLICT DO NOTHING;

CREATE TABLE commerce.product_media_asset (
    product_id bigint NOT NULL REFERENCES commerce.product(id) ON DELETE CASCADE,
    asset_id bigint NOT NULL REFERENCES content.media_asset(id) ON DELETE RESTRICT,
    PRIMARY KEY (product_id, asset_id)
);

CREATE INDEX idx_product_media_asset_asset
    ON commerce.product_media_asset (asset_id, product_id);

CREATE TRIGGER trg_product_media_live_asset
    BEFORE INSERT OR UPDATE OF asset_id ON commerce.product_media_asset
    FOR EACH ROW EXECUTE FUNCTION content.guard_live_media_reference();

COMMENT ON TABLE commerce.product_media_asset IS
    'Validated media-asset references used by product cover, gallery, and SKU images.';

INSERT INTO commerce.product_media_asset (product_id, asset_id)
SELECT DISTINCT refs.product_id, ids.asset_id
FROM (
    SELECT p.id AS product_id, p.cover_url AS image_url
    FROM commerce.product p
    WHERE p.cover_url IS NOT NULL
    UNION ALL
    SELECT pi.product_id, pi.image_url
    FROM commerce.product_image pi
    UNION ALL
    SELECT ps.product_id, ps.image_url
    FROM commerce.product_sku ps
    WHERE ps.image_url IS NOT NULL
) refs,
LATERAL content.site_media_asset_ids(jsonb_build_object('image_url', refs.image_url)::text) ids
JOIN content.media_asset asset ON asset.id = ids.asset_id
WHERE asset.status <> 'DELETED'
ON CONFLICT DO NOTHING;

CREATE OR REPLACE FUNCTION content.guard_media_asset_deletion() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.status = 'DELETED' AND OLD.status <> 'DELETED' AND (
        EXISTS (SELECT 1 FROM content.article_media WHERE asset_id = OLD.id)
        OR EXISTS (SELECT 1 FROM content.article_revision_media WHERE asset_id = OLD.id)
        OR EXISTS (SELECT 1 FROM content.site_media_reference WHERE asset_id = OLD.id)
        OR EXISTS (SELECT 1 FROM commerce.product_description_image WHERE asset_id = OLD.id)
        OR EXISTS (SELECT 1 FROM commerce.product_media_asset WHERE asset_id = OLD.id)
    ) THEN
        RAISE EXCEPTION 'Referenced files cannot be deleted' USING ERRCODE = '23514', CONSTRAINT = 'ck_media_asset_not_in_use';
    END IF;
    RETURN NEW;
END;
$$;
