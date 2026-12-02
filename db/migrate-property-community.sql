SET @community_migration = IF(
    EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = 'property_auction' AND table_name = 'property' AND column_name = 'community'
    ),
    'SELECT 1',
    'ALTER TABLE property_auction.property ADD COLUMN community VARCHAR(128) NULL AFTER address'
);
PREPARE community_migration FROM @community_migration;
EXECUTE community_migration;
DEALLOCATE PREPARE community_migration;
