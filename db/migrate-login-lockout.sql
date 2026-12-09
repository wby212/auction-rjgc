SET @login_attempts_migration = IF(
    EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = 'property_auction' AND table_name = 'app_user' AND column_name = 'failed_login_attempts'
    ),
    'SELECT 1',
    'ALTER TABLE property_auction.app_user ADD COLUMN failed_login_attempts TINYINT UNSIGNED NOT NULL DEFAULT 0'
);
PREPARE login_attempts_migration FROM @login_attempts_migration;
EXECUTE login_attempts_migration;
DEALLOCATE PREPARE login_attempts_migration;

SET @login_lock_migration = IF(
    EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = 'property_auction' AND table_name = 'app_user' AND column_name = 'login_locked_until'
    ),
    'SELECT 1',
    'ALTER TABLE property_auction.app_user ADD COLUMN login_locked_until DATETIME(6) NULL'
);
PREPARE login_lock_migration FROM @login_lock_migration;
EXECUTE login_lock_migration;
DEALLOCATE PREPARE login_lock_migration;
