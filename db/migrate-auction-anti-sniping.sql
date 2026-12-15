-- 延时竞价累计上限（FR-27）：记录场次首次被顺延前的原定截止时间。可重复执行。
SET @anti_sniping_migration = IF(
    EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = 'property_auction' AND table_name = 'auction' AND column_name = 'original_end_at'
    ),
    'SELECT 1',
    'ALTER TABLE property_auction.auction ADD COLUMN original_end_at DATETIME(6) NULL AFTER end_at'
);
PREPARE anti_sniping_migration FROM @anti_sniping_migration;
EXECUTE anti_sniping_migration;
DEALLOCATE PREPARE anti_sniping_migration;
