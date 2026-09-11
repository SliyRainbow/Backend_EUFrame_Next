-- V36: remove the temporary V34 rollback snapshot after the registry was verified.
-- The snapshot is not part of the runtime model and has no application references.
DROP TABLE IF EXISTS content._article_asset_backup_v34;
