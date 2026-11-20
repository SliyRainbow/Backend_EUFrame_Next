-- Existing descriptions remain literal text; rich text requires an explicit format.
ALTER TABLE commerce.product
    ADD COLUMN description_format varchar(16) NOT NULL DEFAULT 'PLAIN_TEXT',
    ADD CONSTRAINT ck_product_description_format CHECK (description_format IN ('PLAIN_TEXT', 'HTML'));
COMMENT ON COLUMN commerce.product.description_format IS
    'PLAIN_TEXT preserves legacy descriptions; HTML is sanitized product rich text.';

-- Only parsed img elements grant public access. Literal links in description text do not.
CREATE TABLE commerce.product_description_image (
    product_id bigint NOT NULL REFERENCES commerce.product(id) ON DELETE CASCADE,
    asset_id bigint NOT NULL REFERENCES content.media_asset(id) ON DELETE RESTRICT,
    PRIMARY KEY (product_id, asset_id)
);
CREATE INDEX idx_product_description_image_asset ON commerce.product_description_image(asset_id, product_id);
CREATE TRIGGER trg_product_description_live_asset BEFORE INSERT OR UPDATE OF asset_id ON commerce.product_description_image
    FOR EACH ROW EXECUTE FUNCTION content.guard_live_media_reference();
COMMENT ON TABLE commerce.product_description_image IS
    'Validated body-image references. Product gallery and cover remain separate.';

CREATE OR REPLACE FUNCTION content.guard_media_asset_deletion() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.status = 'DELETED' AND OLD.status <> 'DELETED' AND (
        EXISTS (SELECT 1 FROM content.article_media WHERE asset_id = OLD.id)
        OR EXISTS (SELECT 1 FROM content.article_revision_media WHERE asset_id = OLD.id)
        OR EXISTS (SELECT 1 FROM content.site_media_reference WHERE asset_id = OLD.id)
        OR EXISTS (SELECT 1 FROM commerce.product_description_image WHERE asset_id = OLD.id)
    ) THEN
        RAISE EXCEPTION 'Referenced files cannot be deleted' USING ERRCODE = '23514', CONSTRAINT = 'ck_media_asset_not_in_use';
    END IF;
    RETURN NEW;
END;
$$;
