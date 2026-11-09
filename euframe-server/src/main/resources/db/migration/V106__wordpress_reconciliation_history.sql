-- Offline import facts. These tables never participate in checkout, payment callbacks,
-- fulfillment, entitlement grants or merchant settlement. Original files stay outside Git.
CREATE TABLE system.data_import_batch (
    id varchar(80) PRIMARY KEY,
    source_system varchar(64) NOT NULL,
    source_sha256 char(64) NOT NULL CHECK (source_sha256 ~ '^[0-9a-f]{64}$'),
    plan_sha256 char(64) NOT NULL CHECK (plan_sha256 ~ '^[0-9a-f]{64}$'),
    summary jsonb NOT NULL CHECK (jsonb_typeof(summary) = 'object'),
    applied_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (source_system, source_sha256)
);
COMMENT ON TABLE system.data_import_batch IS
    'Committed offline reconciliation batches; written in the same transaction as all imported facts. No credentials or source payloads.';

CREATE TABLE identity.legacy_account (
    source_system varchar(64) NOT NULL,
    source_user_id bigint NOT NULL CHECK (source_user_id > 0),
    user_id bigint NOT NULL REFERENCES identity.user_account(id) ON DELETE RESTRICT,
    source_points bigint NOT NULL CHECK (source_points >= 0),
    source_balance numeric(19,2) NOT NULL CHECK (source_balance >= 0),
    source_experience bigint NOT NULL CHECK (source_experience >= 0),
    batch_id varchar(80) NOT NULL REFERENCES system.data_import_batch(id) ON DELETE RESTRICT,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (source_system, source_user_id),
    UNIQUE (source_system, user_id)
);
COMMENT ON TABLE identity.legacy_account IS
    'Verified legacy identity mapping and last reconciled source totals; current totals also include native site transactions. Not an OAuth binding.';
CREATE INDEX idx_legacy_account_user ON identity.legacy_account(user_id);
CREATE INDEX idx_legacy_account_batch ON identity.legacy_account(batch_id);

CREATE TABLE commerce.legacy_order (
    source_system varchar(64) NOT NULL,
    source_order_id bigint NOT NULL CHECK (source_order_id > 0),
    source_user_id bigint NOT NULL,
    order_no varchar(100) NOT NULL,
    order_kind varchar(24) NOT NULL CHECK (order_kind IN ('MEMBERSHIP','RECHARGE','PRODUCT','POINTS_EXCHANGE')),
    status varchar(24) NOT NULL CHECK (status IN ('PAID','REFUNDED','UNPAID')),
    source_status varchar(16) NOT NULL,
    payment_method varchar(40) NOT NULL,
    source_payment_reference bigint,
    currency varchar(8) NOT NULL CHECK (currency IN ('CNY','POINTS','NONE')),
    listed_value numeric(19,2) NOT NULL CHECK (listed_value >= 0),
    paid_value numeric(19,2) NOT NULL CHECK (paid_value >= 0),
    source_product_id bigint,
    source_sku varchar(160),
    product_title varchar(255),
    sku_name varchar(255),
    quantity integer NOT NULL CHECK (quantity BETWEEN 1 AND 999),
    shipping_status varchar(24),
    after_sale_status varchar(24),
    refund_value numeric(19,2) CHECK (refund_value IS NULL OR refund_value >= 0),
    source_created_at timestamptz NOT NULL,
    source_paid_at timestamptz,
    batch_id varchar(80) NOT NULL REFERENCES system.data_import_batch(id) ON DELETE RESTRICT,
    imported_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (source_system, source_order_id),
    UNIQUE (source_system, order_no),
    FOREIGN KEY (source_system, source_user_id) REFERENCES identity.legacy_account(source_system, source_user_id) ON DELETE RESTRICT,
    CHECK (currency <> 'POINTS' OR (trunc(listed_value) = listed_value AND trunc(paid_value) = paid_value))
);
CREATE INDEX idx_legacy_order_user ON commerce.legacy_order(source_system, source_user_id, source_created_at DESC, source_order_id DESC);
CREATE INDEX idx_legacy_order_batch ON commerce.legacy_order(batch_id);
COMMENT ON TABLE commerce.legacy_order IS
    'Legacy order evidence with original units and statuses. Original product IDs are not EUFrame product IDs. Does not grant access, reserve stock, refund or settle.';

CREATE TABLE commerce.legacy_payment (
    source_system varchar(64) NOT NULL,
    source_payment_id bigint NOT NULL CHECK (source_payment_id > 0),
    payment_no varchar(100) NOT NULL,
    method varchar(40) NOT NULL,
    currency varchar(8) NOT NULL CHECK (currency IN ('CNY','POINTS')),
    amount numeric(19,2) NOT NULL CHECK (amount >= 0),
    status varchar(16) NOT NULL CHECK (status IN ('PAID','UNPAID')),
    channel_trade_no varchar(160),
    source_created_at timestamptz NOT NULL,
    source_paid_at timestamptz,
    batch_id varchar(80) NOT NULL REFERENCES system.data_import_batch(id) ON DELETE RESTRICT,
    imported_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (source_system, source_payment_id),
    UNIQUE (source_system, payment_no),
    CHECK (currency <> 'POINTS' OR trunc(amount) = amount)
);
COMMENT ON TABLE commerce.legacy_payment IS
    'Historical payment receipt, including combined payments. Receipt paid state is distinct from subsequent order refund state; never a callback command.';
CREATE INDEX idx_legacy_payment_batch ON commerce.legacy_payment(batch_id);

CREATE TABLE commerce.legacy_order_payment (
    source_system varchar(64) NOT NULL,
    source_order_id bigint NOT NULL,
    source_payment_id bigint NOT NULL,
    PRIMARY KEY (source_system, source_order_id, source_payment_id),
    FOREIGN KEY (source_system, source_order_id) REFERENCES commerce.legacy_order(source_system, source_order_id) ON DELETE RESTRICT,
    FOREIGN KEY (source_system, source_payment_id) REFERENCES commerce.legacy_payment(source_system, source_payment_id) ON DELETE RESTRICT
);
CREATE INDEX idx_legacy_order_payment_receipt ON commerce.legacy_order_payment(source_system, source_payment_id);

CREATE TABLE ledger.legacy_wallet_entry (
    source_system varchar(64) NOT NULL,
    source_user_id bigint NOT NULL,
    asset_type varchar(16) NOT NULL CHECK (asset_type IN ('BALANCE','POINTS')),
    source_record_key char(64) NOT NULL CHECK (source_record_key ~ '^[0-9a-f]{64}$'),
    amount numeric(19,2) NOT NULL,
    balance_after numeric(19,2) NOT NULL,
    event_type varchar(100) NOT NULL,
    source_order_no varchar(100),
    description text,
    source_created_at timestamptz NOT NULL,
    batch_id varchar(80) NOT NULL REFERENCES system.data_import_batch(id) ON DELETE RESTRICT,
    imported_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (source_system, source_user_id, asset_type, source_record_key),
    FOREIGN KEY (source_system, source_user_id) REFERENCES identity.legacy_account(source_system, source_user_id) ON DELETE RESTRICT,
    CHECK (asset_type <> 'POINTS' OR (trunc(amount) = amount AND trunc(balance_after) = balance_after))
);
CREATE INDEX idx_legacy_wallet_user_time ON ledger.legacy_wallet_entry(source_system, source_user_id, source_created_at DESC);
CREATE INDEX idx_legacy_wallet_batch ON ledger.legacy_wallet_entry(batch_id);
COMMENT ON TABLE ledger.legacy_wallet_entry IS
    'Source retained history (WordPress truncates per-user lists). Never replay into the live wallet; latest source totals are reconciled once. Historical negative balances remain evidence.';

CREATE TABLE growth.legacy_experience_entry (
    source_system varchar(64) NOT NULL,
    source_user_id bigint NOT NULL,
    source_record_key char(64) NOT NULL CHECK (source_record_key ~ '^[0-9a-f]{64}$'),
    amount bigint NOT NULL,
    experience_after bigint NOT NULL,
    event_type varchar(100) NOT NULL,
    source_created_at timestamptz NOT NULL,
    batch_id varchar(80) NOT NULL REFERENCES system.data_import_batch(id) ON DELETE RESTRICT,
    imported_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (source_system, source_user_id, source_record_key),
    FOREIGN KEY (source_system, source_user_id) REFERENCES identity.legacy_account(source_system, source_user_id) ON DELETE RESTRICT
);
CREATE INDEX idx_legacy_experience_user_time ON growth.legacy_experience_entry(source_system, source_user_id, source_created_at DESC);
CREATE INDEX idx_legacy_experience_batch ON growth.legacy_experience_entry(batch_id);
COMMENT ON TABLE growth.legacy_experience_entry IS
    'Retained source experience events; incomplete history, never replayed as new rewards.';
