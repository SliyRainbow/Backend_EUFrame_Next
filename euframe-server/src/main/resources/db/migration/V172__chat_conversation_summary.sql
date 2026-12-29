-- Per-user conversation summary projection for bounded index-scan chat inbox pagination.
-- Maintained synchronously by an AFTER INSERT trigger on message.chat_message so inbox
-- reads avoid full-history GROUP BY aggregation over message.chat_message.
CREATE TABLE message.chat_conversation_summary (
    user_id         bigint NOT NULL,
    peer_id         bigint NOT NULL,
    last_message_id bigint NOT NULL,
    CONSTRAINT pk_chat_conversation_summary PRIMARY KEY (user_id, peer_id),
    CONSTRAINT ck_chat_conversation_summary_participants CHECK (user_id <> peer_id),
    CONSTRAINT fk_chat_conversation_summary_user FOREIGN KEY (user_id)
        REFERENCES identity.user_account(id) ON DELETE RESTRICT,
    CONSTRAINT fk_chat_conversation_summary_peer FOREIGN KEY (peer_id)
        REFERENCES identity.user_account(id) ON DELETE RESTRICT,
    CONSTRAINT fk_chat_conversation_summary_last_message FOREIGN KEY (last_message_id)
        REFERENCES message.chat_message(id) ON DELETE CASCADE
);

CREATE INDEX idx_chat_conversation_summary_user_recent
    ON message.chat_conversation_summary (user_id, last_message_id DESC);

CREATE INDEX idx_chat_conversation_summary_peer
    ON message.chat_conversation_summary (peer_id);

CREATE INDEX idx_chat_conversation_summary_last_message
    ON message.chat_conversation_summary (last_message_id);

COMMENT ON TABLE message.chat_conversation_summary IS
    '按用户维护的私信会话摘要投影表：记录每个对话方的最新消息 ID，供会话列表走索引分页。';

-- Backfill existing conversations for both participant directions.
INSERT INTO message.chat_conversation_summary (user_id, peer_id, last_message_id)
SELECT user_id, peer_id, MAX(id) AS last_message_id
FROM (
    SELECT sender_id AS user_id, receiver_id AS peer_id, id
    FROM message.chat_message
    UNION ALL
    SELECT receiver_id AS user_id, sender_id AS peer_id, id
    FROM message.chat_message
) participants
GROUP BY user_id, peer_id
ORDER BY user_id, peer_id
ON CONFLICT (user_id, peer_id) DO UPDATE
    SET last_message_id = GREATEST(message.chat_conversation_summary.last_message_id, EXCLUDED.last_message_id);

-- Upsert both participant rows in deterministic (user_id, peer_id) order to avoid deadlocks.
CREATE OR REPLACE FUNCTION message.trg_sync_chat_conversation_summary()
    RETURNS trigger
    LANGUAGE plpgsql
AS $$
DECLARE
    v_first_user  bigint := LEAST(NEW.sender_id, NEW.receiver_id);
    v_second_user bigint := GREATEST(NEW.sender_id, NEW.receiver_id);
BEGIN
    INSERT INTO message.chat_conversation_summary (user_id, peer_id, last_message_id)
    VALUES (v_first_user, v_second_user, NEW.id)
    ON CONFLICT (user_id, peer_id) DO UPDATE
        SET last_message_id = GREATEST(message.chat_conversation_summary.last_message_id, EXCLUDED.last_message_id);

    INSERT INTO message.chat_conversation_summary (user_id, peer_id, last_message_id)
    VALUES (v_second_user, v_first_user, NEW.id)
    ON CONFLICT (user_id, peer_id) DO UPDATE
        SET last_message_id = GREATEST(message.chat_conversation_summary.last_message_id, EXCLUDED.last_message_id);

    RETURN NULL;
END;
$$;

CREATE TRIGGER trg_chat_message_sync_conversation_summary
    AFTER INSERT ON message.chat_message
    FOR EACH ROW
    EXECUTE FUNCTION message.trg_sync_chat_conversation_summary();
