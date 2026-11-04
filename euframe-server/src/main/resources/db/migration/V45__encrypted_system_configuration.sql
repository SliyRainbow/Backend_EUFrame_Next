-- Plaintext field values are migrated by SystemConfigurationSecrets with the
-- configured deployment key before the configuration service can be used.
ALTER TABLE system.configuration ADD COLUMN encrypted_secrets text NOT NULL DEFAULT '';
COMMENT ON COLUMN system.configuration.encrypted_secrets IS 'AES-256-GCM credential envelope bound to configuration key; never returned to browsers or Redis caches.';
