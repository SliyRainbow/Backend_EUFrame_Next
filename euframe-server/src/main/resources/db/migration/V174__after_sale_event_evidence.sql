-- V174: 售后时间线事件级私有凭证图片。
--
-- 1. commerce.after_sale_event_evidence：将私有媒体资产按顺序绑定到具体的 commerce.after_sale_event 记录
--    （买家发起售后、商户拒绝提供反证、买家申请平台介入补充举证），每个事件最多 6 张（sort_order 0..5）。
-- 2. 更新 content.guard_media_asset_deletion()：已被售后凭证引用的媒体资产不允许软删除。

CREATE TABLE commerce.after_sale_event_evidence (
    event_id       bigint      NOT NULL,
    media_asset_id bigint      NOT NULL,
    sort_order     smallint    NOT NULL,
    created_at     timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (event_id, media_asset_id),
    CONSTRAINT fk_after_sale_event_evidence_event FOREIGN KEY (event_id)
        REFERENCES commerce.after_sale_event (id) ON DELETE CASCADE,
    CONSTRAINT fk_after_sale_event_evidence_asset FOREIGN KEY (media_asset_id)
        REFERENCES content.media_asset (id) ON DELETE RESTRICT,
    CONSTRAINT uk_after_sale_event_evidence_order UNIQUE (event_id, sort_order),
    CONSTRAINT ck_after_sale_event_evidence_sort_order CHECK (sort_order >= 0 AND sort_order < 6)
);

CREATE INDEX idx_after_sale_event_evidence_asset
    ON commerce.after_sale_event_evidence (media_asset_id, event_id);

COMMENT ON TABLE commerce.after_sale_event_evidence IS
    'Ordered private evidence image references attached to an after-sale timeline event (at most 6 per event).';

CREATE OR REPLACE FUNCTION content.guard_media_asset_deletion() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.status = 'DELETED' AND OLD.status <> 'DELETED' AND (
        EXISTS (SELECT 1 FROM content.article_media WHERE asset_id = OLD.id)
        OR EXISTS (SELECT 1 FROM content.article_revision_media WHERE asset_id = OLD.id)
        OR EXISTS (SELECT 1 FROM content.document_image WHERE asset_id = OLD.id)
        OR EXISTS (SELECT 1 FROM content.site_media_reference WHERE asset_id = OLD.id)
        OR EXISTS (SELECT 1 FROM commerce.product_description_image WHERE asset_id = OLD.id)
        OR EXISTS (SELECT 1 FROM commerce.product_media_asset WHERE asset_id = OLD.id)
        OR EXISTS (SELECT 1 FROM commerce.after_sale_event_evidence WHERE media_asset_id = OLD.id)
    ) THEN
        RAISE EXCEPTION 'Referenced files cannot be deleted' USING ERRCODE = '23514', CONSTRAINT = 'ck_media_asset_not_in_use';
    END IF;
    RETURN NEW;
END;
$$;
