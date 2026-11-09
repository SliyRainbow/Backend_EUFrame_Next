-- Transaction snapshots belong to their business tables. Missing imported facts must
-- not weaken new checkout, shipment or payment invariants.

-- A renamed plan must not rewrite the display of an already completed purchase.
UPDATE identity.content_access_pass_purchase p
SET plan_name = plan.name
FROM identity.content_access_pass_plan plan
WHERE p.plan_id = plan.id AND p.plan_name IS NULL;

ALTER TABLE identity.content_access_pass_purchase
    ALTER COLUMN plan_name SET NOT NULL,
    DROP CONSTRAINT ck_content_access_pass_purchase_evidence,
    ADD CONSTRAINT ck_content_access_pass_purchase_name CHECK (length(btrim(plan_name)) > 0),
    ADD CONSTRAINT ck_content_access_pass_purchase_evidence CHECK (
        import_batch_id IS NOT NULL
        OR (plan_id IS NOT NULL AND expiry_known AND age_attested IS NOT NULL
            AND payment_method IN ('POINTS','BALANCE') AND pass_change <> 'UNKNOWN')),
    ADD CONSTRAINT ck_content_access_pass_purchase_expiry CHECK (expiry_known OR expires_at IS NULL);
COMMENT ON COLUMN identity.content_access_pass_purchase.plan_name IS
    'Plan title at purchase time. Immutable transaction snapshot, independent of later catalog edits.';

-- Explicit delivery semantics: a courier shipment has both tracking fields;
-- an offline delivery has neither. UNKNOWN is only allowed before shipment.
ALTER TABLE commerce.order_shipment
    DROP CONSTRAINT ck_order_shipment_shipped,
    ADD CONSTRAINT ck_order_shipment_shipped CHECK (
        (shipped_at IS NULL AND carrier IS NULL AND tracking_no IS NULL AND confirmed_at IS NULL)
        OR (shipped_at IS NOT NULL AND (
            (delivery_method = 'EXPRESS' AND carrier IS NOT NULL AND tracking_no IS NOT NULL
                AND length(btrim(carrier)) > 0 AND length(btrim(tracking_no)) > 0)
            OR (delivery_method = 'OFFLINE' AND carrier IS NULL AND tracking_no IS NULL))));
COMMENT ON COLUMN commerce.order_shipment.delivery_method IS
    'EXPRESS requires tracking on shipment; OFFLINE preserves confirmed handover without fabricated tracking; UNKNOWN is unshipped.';

ALTER TABLE commerce.wallet_recharge
    ADD CONSTRAINT ck_wallet_recharge_channel CHECK (length(btrim(channel)) > 0);
ALTER TABLE commerce.shop_order
    ADD CONSTRAINT ck_shop_order_external_settlement CHECK (settlement_mode <> 'EXTERNAL' OR settled_at IS NULL);

-- Candidate scans should only visit orders eligible for this platform's settlement.
DROP INDEX commerce.idx_shop_order_unsettled;
CREATE INDEX idx_shop_order_unsettled ON commerce.shop_order (id)
    WHERE status = 'FULFILLED' AND settled_at IS NULL AND settlement_mode = 'AUTOMATIC';
