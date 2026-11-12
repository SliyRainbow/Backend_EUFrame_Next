-- Persist binding use before upload sessions are created; selection and administration share a short configuration lock.
ALTER TABLE system.storage_location ADD COLUMN binding_locked_at timestamptz;

UPDATE system.storage_location location
SET binding_locked_at = CURRENT_TIMESTAMP
WHERE location.location_code IN (
    SELECT storage_location_code FROM content.media_asset
    UNION
    SELECT storage_location_code FROM content.media_upload_session
);

COMMENT ON COLUMN system.storage_location.binding_locked_at IS
    'First upload selection or existing reference. Established storage binding fields remain immutable after this timestamp.';
