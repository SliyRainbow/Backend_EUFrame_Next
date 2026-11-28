-- Built-in cloud adapters deliver bytes directly. Existing buckets, keys and asset IDs are unchanged.
UPDATE system.storage_location
SET delivery_mode = 'provider-presign', updated_at = CURRENT_TIMESTAMP
WHERE provider_kind IN ('s3', '123pan') AND delivery_mode = 'application-stream';
