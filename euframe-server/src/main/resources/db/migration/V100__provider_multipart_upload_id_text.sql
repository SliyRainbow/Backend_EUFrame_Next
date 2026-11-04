-- Multipart upload IDs are opaque provider tokens. R2 currently returns IDs longer than 255 characters.
-- Keep the complete token so part authorization, completion and cleanup refer to the same remote upload.
ALTER TABLE content.media_upload_session ALTER COLUMN provider_upload_id TYPE text;
COMMENT ON COLUMN content.media_upload_session.provider_upload_id IS
    'Opaque multipart upload identifier returned by the storage provider; must not be truncated';
