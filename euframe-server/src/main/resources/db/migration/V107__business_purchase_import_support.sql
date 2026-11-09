-- Purchases belong to the ordinary business tables, irrespective of their origin.
-- Import provenance controls incomplete evidence; it never grants money or access.
ALTER TABLE commerce.shop_order
    ADD COLUMN import_batch_id varchar(80) REFERENCES system.data_import_batch(id) ON DELETE RESTRICT,
    ADD COLUMN settlement_mode varchar(16) NOT NULL DEFAULT 'AUTOMATIC',
    ADD CONSTRAINT ck_shop_order_settlement_mode CHECK (settlement_mode IN ('AUTOMATIC','EXTERNAL'));
COMMENT ON COLUMN commerce.shop_order.settlement_mode IS
    'AUTOMATIC: settle in this platform; EXTERNAL: settlement is managed outside this platform, never credit twice.';
CREATE INDEX idx_shop_order_import_batch ON commerce.shop_order(import_batch_id) WHERE import_batch_id IS NOT NULL;

ALTER TABLE commerce.order_shipment
    ADD COLUMN delivery_method varchar(16) NOT NULL DEFAULT 'EXPRESS',
    DROP CONSTRAINT ck_order_shipment_shipped,
    ADD CONSTRAINT ck_order_shipment_delivery_method CHECK (delivery_method IN ('EXPRESS','OFFLINE','UNKNOWN')),
    ADD CONSTRAINT ck_order_shipment_shipped CHECK (
        (carrier IS NULL AND tracking_no IS NULL AND shipped_at IS NULL)
        OR (shipped_at IS NOT NULL AND (
            (carrier IS NOT NULL AND tracking_no IS NOT NULL AND length(btrim(carrier))>0 AND length(btrim(tracking_no))>0)
            OR (delivery_method IN ('OFFLINE','UNKNOWN') AND carrier IS NULL AND tracking_no IS NULL))));

ALTER TABLE commerce.payment_attempt
    ADD COLUMN gateway_payment_no varchar(100),
    ADD COLUMN import_batch_id varchar(80) REFERENCES system.data_import_batch(id) ON DELETE RESTRICT;
COMMENT ON COLUMN commerce.payment_attempt.gateway_payment_no IS
    'Gateway merchant payment number; can be shared by allocations of a combined payment. pay_no identifies this order allocation.';
CREATE INDEX idx_payment_attempt_import_batch ON commerce.payment_attempt(import_batch_id) WHERE import_batch_id IS NOT NULL;

ALTER TABLE commerce.wallet_recharge
    ADD COLUMN channel varchar(32) NOT NULL DEFAULT 'EPAY',
    ADD COLUMN import_batch_id varchar(80) REFERENCES system.data_import_batch(id) ON DELETE RESTRICT,
    DROP CONSTRAINT ck_wallet_recharge_status,
    DROP CONSTRAINT ck_wallet_recharge_paid,
    ADD CONSTRAINT ck_wallet_recharge_status CHECK (status IN ('CREATED','PAID','REFUNDED','CLOSED')),
    ADD CONSTRAINT ck_wallet_recharge_paid CHECK ((status IN ('PAID','REFUNDED')) = (paid_at IS NOT NULL));
CREATE INDEX idx_wallet_recharge_user_created ON commerce.wallet_recharge(user_id,created_at DESC,id DESC);
CREATE INDEX idx_wallet_recharge_import_batch ON commerce.wallet_recharge(import_batch_id) WHERE import_batch_id IS NOT NULL;

ALTER TABLE identity.content_access_pass_purchase
    ALTER COLUMN plan_id DROP NOT NULL,
    ALTER COLUMN purchase_no TYPE varchar(100),
    ALTER COLUMN age_attested DROP NOT NULL,
    ADD COLUMN plan_name varchar(80),
    ADD COLUMN expiry_known boolean NOT NULL DEFAULT true,
    ADD COLUMN import_batch_id varchar(80) REFERENCES system.data_import_batch(id) ON DELETE RESTRICT,
    DROP CONSTRAINT ck_content_access_pass_purchase_paid,
    DROP CONSTRAINT ck_content_access_pass_purchase_change,
    DROP CONSTRAINT ck_content_access_pass_purchase_age,
    ADD CONSTRAINT ck_content_access_pass_purchase_paid CHECK (
        (payment_method='POINTS' AND paid_points IS NOT NULL AND paid_points>0 AND paid_amount IS NULL)
        OR (payment_method='BALANCE' AND paid_amount IS NOT NULL AND paid_amount>0 AND paid_points IS NULL)
        OR (payment_method='REDEMPTION' AND paid_amount IS NULL AND paid_points IS NULL AND import_batch_id IS NOT NULL)),
    ADD CONSTRAINT ck_content_access_pass_purchase_change CHECK (pass_change IN ('GRANT','EXTEND','UPGRADE','UNKNOWN')),
    ADD CONSTRAINT ck_content_access_pass_purchase_evidence CHECK (
        (import_batch_id IS NOT NULL AND plan_name IS NOT NULL AND length(btrim(plan_name))>0)
        OR (plan_id IS NOT NULL AND expiry_known AND age_attested IS NOT NULL AND pass_change<>'UNKNOWN')),
    ADD CONSTRAINT ck_content_access_pass_purchase_age CHECK (
        max_rating='TEEN' OR age_attested IS TRUE OR (import_batch_id IS NOT NULL AND age_attested IS NULL));
COMMENT ON COLUMN identity.content_access_pass_purchase.age_attested IS
    'NULL means the imported record has no age declaration evidence; it must not be rewritten as true.';
COMMENT ON COLUMN identity.content_access_pass_purchase.expiry_known IS
    'Distinguishes an unknown historical expiry from a known permanent entitlement. Purchases never re-grant access during import.';
CREATE INDEX idx_content_pass_purchase_user_created ON identity.content_access_pass_purchase(user_id,created_at DESC,id DESC);
CREATE INDEX idx_content_pass_purchase_import_batch ON identity.content_access_pass_purchase(import_batch_id) WHERE import_batch_id IS NOT NULL;
