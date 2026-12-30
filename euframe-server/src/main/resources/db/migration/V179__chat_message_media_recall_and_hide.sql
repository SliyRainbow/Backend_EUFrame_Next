-- V179: 私信图片附件、2 分钟内消息撤回与按用户隐藏会话。
--
-- 1. message.chat_message：新增 media_asset_id（私有图片资产）与 recalled_at（撤回时间），
--    放宽内容非空约束以支持纯图片消息与已撤回消息，并建立活跃图片资产部分索引。
-- 2. message.chat_conversation_summary：新增 hidden_at（仅对当前用户生效的隐藏时间戳），
--    并在新消息插入触发器中自动清除双方的 hidden_at 以恢复会话可见性。
-- 3. content.guard_media_asset_deletion()：保护未撤回私信引用的私有图片不被软删除。

ALTER TABLE message.chat_message
    ADD COLUMN media_asset_id bigint,
    ADD COLUMN recalled_at timestamptz;

ALTER TABLE message.chat_message
    ADD CONSTRAINT fk_chat_message_media_asset FOREIGN KEY (media_asset_id)
        REFERENCES content.media_asset (id) ON DELETE RESTRICT;

ALTER TABLE message.chat_message
    DROP CONSTRAINT ck_chat_message_content;

ALTER TABLE message.chat_message
    ADD CONSTRAINT ck_chat_message_content
        CHECK (recalled_at IS NOT NULL OR media_asset_id IS NOT NULL OR length(btrim(content)) > 0),
    ADD CONSTRAINT ck_chat_message_recalled_media
        CHECK (recalled_at IS NULL OR media_asset_id IS NULL);

CREATE INDEX idx_chat_message_media_asset
    ON message.chat_message (media_asset_id)
    WHERE media_asset_id IS NOT NULL AND recalled_at IS NULL;

ALTER TABLE message.chat_conversation_summary
    ADD COLUMN hidden_at timestamptz;

DROP INDEX message.idx_chat_conversation_summary_user_recent;
CREATE INDEX idx_chat_conversation_summary_user_recent
    ON message.chat_conversation_summary (user_id, last_message_id DESC)
    WHERE hidden_at IS NULL;

CREATE OR REPLACE FUNCTION message.trg_sync_chat_conversation_summary()
    RETURNS trigger
    LANGUAGE plpgsql
AS $$
DECLARE
    v_first_user  bigint := LEAST(NEW.sender_id, NEW.receiver_id);
    v_second_user bigint := GREATEST(NEW.sender_id, NEW.receiver_id);
BEGIN
    INSERT INTO message.chat_conversation_summary (user_id, peer_id, last_message_id, hidden_at)
    VALUES (v_first_user, v_second_user, NEW.id, NULL)
    ON CONFLICT (user_id, peer_id) DO UPDATE
        SET last_message_id = GREATEST(message.chat_conversation_summary.last_message_id, EXCLUDED.last_message_id),
            hidden_at = CASE
                WHEN EXCLUDED.last_message_id > message.chat_conversation_summary.last_message_id THEN NULL
                ELSE message.chat_conversation_summary.hidden_at
            END;

    INSERT INTO message.chat_conversation_summary (user_id, peer_id, last_message_id, hidden_at)
    VALUES (v_second_user, v_first_user, NEW.id, NULL)
    ON CONFLICT (user_id, peer_id) DO UPDATE
        SET last_message_id = GREATEST(message.chat_conversation_summary.last_message_id, EXCLUDED.last_message_id),
            hidden_at = CASE
                WHEN EXCLUDED.last_message_id > message.chat_conversation_summary.last_message_id THEN NULL
                ELSE message.chat_conversation_summary.hidden_at
            END;

    RETURN NULL;
END;
$$;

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
        OR EXISTS (SELECT 1 FROM message.chat_message WHERE media_asset_id = OLD.id AND recalled_at IS NULL)
    ) THEN
        RAISE EXCEPTION 'Referenced files cannot be deleted' USING ERRCODE = '23514', CONSTRAINT = 'ck_media_asset_not_in_use';
    END IF;
    RETURN NEW;
END;
$$;
