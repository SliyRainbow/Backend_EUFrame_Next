-- Normalize unpublished receipts once, so runtime consumers accept only the watermark contract.
DO $$
DECLARE
    event record;
    first_reader bigint;
    last_reader bigint;
    watermark bigint;
    received_ids bigint;
    requested_ids bigint;
BEGIN
    FOR event IN SELECT id, payload FROM message.outbox_event
        WHERE event_type = 'PRIVATE_CONVERSATION_READ' AND status <> 'PUBLISHED'
        FOR UPDATE
    LOOP
        IF event.payload->>'readerId' IS NOT NULL AND event.payload->>'readThroughId' IS NOT NULL THEN
            UPDATE message.outbox_event SET payload = payload - 'messageIds' WHERE id = event.id;
            CONTINUE;
        END IF;
        IF jsonb_typeof(event.payload->'messageIds') IS DISTINCT FROM 'array' THEN
            RAISE EXCEPTION 'An unpublished conversation receipt has no resolvable watermark: %', event.id;
        END IF;
        SELECT count(DISTINCT value::bigint) INTO requested_ids
        FROM jsonb_array_elements_text(event.payload->'messageIds');
        SELECT min(receiver_id), max(receiver_id), max(message.id), count(*)
        INTO first_reader, last_reader, watermark, received_ids
        FROM message.chat_message message
        WHERE message.sender_id = (event.payload->>'senderId')::bigint AND message.status = 2
          AND message.id IN (SELECT value::bigint FROM jsonb_array_elements_text(event.payload->'messageIds'));
        IF requested_ids = 0 OR received_ids <> requested_ids OR first_reader IS DISTINCT FROM last_reader THEN
            RAISE EXCEPTION 'An unpublished conversation receipt cannot be mapped safely: %', event.id;
        END IF;
        UPDATE message.outbox_event
        SET payload = jsonb_build_object('senderId', event.payload->'senderId', 'readerId', first_reader, 'readThroughId', watermark)
        WHERE id = event.id;
    END LOOP;
END $$;
