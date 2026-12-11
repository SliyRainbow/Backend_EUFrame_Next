-- V149: 商城商品主图介绍视频字段、媒体引用同步触发器与历史商品视频回填。
--
-- 1. commerce.product 新增可空的 video_url 列及非空白 CHECK 约束，承载单商品主图介绍视频地址。
-- 2. 重建 commerce.product 上的 trg_site_media_reference 触发器，纳入 video_url 列以保护被引用的站内视频资产不被误删。
-- 3. 更新 commerce.product_media_asset 表注释，涵盖商品封面、主图视频、图册及规格图资产引用。
-- 4. 为旧站迁移商品《伟大战争：天角落日》第三批预售（已结束）回填已入库的介绍视频资产，并同步 commerce.product_media_asset。

ALTER TABLE commerce.product
    ADD COLUMN video_url varchar(500),
    ADD CONSTRAINT ck_product_video_url CHECK (
        video_url IS NULL OR length(btrim(video_url)) > 0
    );

COMMENT ON COLUMN commerce.product.video_url IS
    'Optional main showcase video URL displayed on the product detail stage.';

COMMENT ON TABLE commerce.product_media_asset IS
    'Validated media-asset references used by product cover, showcase video, gallery, and SKU images.';

DROP TRIGGER trg_site_media_reference ON commerce.product;

CREATE TRIGGER trg_site_media_reference
    AFTER INSERT OR DELETE OR UPDATE OF cover_url, video_url, description ON commerce.product
    FOR EACH ROW EXECUTE FUNCTION content.sync_site_media_reference('id', 'cover_url', 'video_url', 'description');

WITH legacy_video AS (
    SELECT asset.id AS asset_id,
           '/api/v1/media/' || asset.id || '/content' AS content_url
    FROM content.media_asset asset
    WHERE asset.storage_key = 'uploads/2026/02/20260216191858378-petal_20260130_001505.mp4'
      AND asset.media_kind = 'VIDEO'
      AND asset.status <> 'DELETED'
    ORDER BY asset.id ASC
    LIMIT 1
),
updated_products AS (
    UPDATE commerce.product p
    SET video_url = lv.content_url
    FROM legacy_video lv
    WHERE p.video_url IS NULL
      AND p.title = '《伟大战争：天角落日》第三批预售（已结束）'
    RETURNING p.id AS product_id, lv.asset_id
)
INSERT INTO commerce.product_media_asset (product_id, asset_id)
SELECT up.product_id, up.asset_id
FROM updated_products up
ON CONFLICT DO NOTHING;
