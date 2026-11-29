ALTER TABLE message.chat_message ADD COLUMN client_id varchar(64);
CREATE UNIQUE INDEX uk_chat_message_client_id ON message.chat_message(sender_id, receiver_id, client_id)
    WHERE client_id IS NOT NULL;

CREATE TABLE commerce.additional_payment_receipt (
    payment_attempt_id bigint NOT NULL REFERENCES commerce.payment_attempt(id),
    channel_trade_no varchar(64) NOT NULL,
    received_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (payment_attempt_id, channel_trade_no)
);

CREATE TABLE commerce.additional_recharge_receipt (
    wallet_recharge_id bigint NOT NULL REFERENCES commerce.wallet_recharge(id),
    channel_trade_no varchar(64) NOT NULL,
    received_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (wallet_recharge_id, channel_trade_no)
);
