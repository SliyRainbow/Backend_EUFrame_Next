CREATE TABLE commerce.checkout_receipt (
    buyer_id bigint NOT NULL REFERENCES identity.user_account(id) ON DELETE CASCADE,
    request_key varchar(80) NOT NULL,
    request_hash varchar(64) CHECK (request_hash IS NULL OR request_hash ~ '^[0-9a-f]{64}$'),
    PRIMARY KEY (buyer_id, request_key)
);

-- Historical orders have no original request body. Preserve their existing replay semantics.
INSERT INTO commerce.checkout_receipt(buyer_id, request_key)
SELECT DISTINCT buyer_user_id, idempotency_key FROM commerce.shop_order WHERE idempotency_key IS NOT NULL;
