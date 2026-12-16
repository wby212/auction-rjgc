CREATE TABLE IF NOT EXISTS property_auction.auction_catalog_revision (
    id TINYINT NOT NULL PRIMARY KEY,
    revision CHAR(36) NOT NULL
) ENGINE=InnoDB;

INSERT IGNORE INTO property_auction.auction_catalog_revision (id, revision) VALUES (1, UUID());
