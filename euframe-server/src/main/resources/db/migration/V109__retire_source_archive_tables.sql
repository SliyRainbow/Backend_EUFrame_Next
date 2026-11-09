-- Move comment attribution into the owning aggregate. Normal new comments still
-- require authentication; this preserves the names attached to existing comments.
ALTER TABLE interaction.comment
    ADD COLUMN guest_author_name varchar(64),
    ADD COLUMN guest_reply_to_name varchar(64),
    ADD CONSTRAINT ck_comment_guest_author_name CHECK (
        guest_author_name IS NULL OR length(btrim(guest_author_name)) > 0),
    ADD CONSTRAINT ck_comment_guest_reply_to_name CHECK (
        guest_reply_to_name IS NULL OR length(btrim(guest_reply_to_name)) > 0);

UPDATE interaction.comment c
SET guest_author_name = g.author_name, guest_reply_to_name = g.reply_to_name
FROM interaction.legacy_guest_attribution g
WHERE g.comment_id = c.id;

COMMENT ON COLUMN interaction.comment.guest_author_name IS
    'Display attribution of a guest-authored comment; never a login identity or authorization subject.';
COMMENT ON COLUMN interaction.comment.guest_reply_to_name IS
    'Name of the guest being addressed when reply_to_user_id identifies a shared system account.';

-- The offline retirement tool exports source mappings/unattributable payments to
-- checksummed private recovery files and drains these tables under exact baseline
-- guards. Refuse to drop any unprocessed facts. No CASCADE and no silent data loss.
DO $retirement$
BEGIN
    IF EXISTS (SELECT 1 FROM commerce.legacy_order)
        OR EXISTS (SELECT 1 FROM commerce.legacy_payment)
        OR EXISTS (SELECT 1 FROM commerce.legacy_order_payment)
        OR EXISTS (SELECT 1 FROM ledger.legacy_wallet_entry)
        OR EXISTS (SELECT 1 FROM growth.legacy_experience_entry)
        OR EXISTS (SELECT 1 FROM identity.legacy_account) THEN
        RAISE EXCEPTION 'Source archive retirement requires verified offline conversion/export before migration';
    END IF;
END
$retirement$;

DROP TABLE interaction.legacy_guest_attribution;
DROP TABLE commerce.legacy_order_payment;
DROP TABLE commerce.legacy_order;
DROP TABLE commerce.legacy_payment;
DROP TABLE ledger.legacy_wallet_entry;
DROP TABLE growth.legacy_experience_entry;
DROP TABLE identity.legacy_account;

COMMENT ON TABLE system.data_import_batch IS
    'Offline maintenance receipts: file/plan hashes, counts and commit time only. No duplicate business records or source payloads.';
