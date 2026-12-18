CREATE DATABASE IF NOT EXISTS property_auction
    CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS property_auction.auction_catalog_revision (
    id TINYINT NOT NULL PRIMARY KEY,
    revision CHAR(36) NOT NULL
) ENGINE=InnoDB;

INSERT IGNORE INTO property_auction.auction_catalog_revision (id, revision) VALUES (1, UUID());

CREATE TABLE IF NOT EXISTS property_auction.app_user (
    id BIGINT NOT NULL AUTO_INCREMENT,
    username VARCHAR(64) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    role ENUM('SELLER', 'REVIEWER', 'BIDDER') NOT NULL,
    failed_login_attempts TINYINT UNSIGNED NOT NULL DEFAULT 0,
    login_locked_until DATETIME(6),
    PRIMARY KEY (id),
    UNIQUE KEY uq_app_user_username (username)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS property_auction.property (
    id BIGINT NOT NULL AUTO_INCREMENT,
    seller_id BIGINT NOT NULL,
    title VARCHAR(255) NOT NULL,
    address VARCHAR(512) NOT NULL,
    community VARCHAR(128),
    area DECIMAL(65, 30) NOT NULL,
    layout VARCHAR(128) NOT NULL,
    image_url VARCHAR(2048),
    PRIMARY KEY (id),
    KEY ix_property_seller (seller_id, id),
    CONSTRAINT fk_property_seller FOREIGN KEY (seller_id) REFERENCES app_user (id),
    CONSTRAINT chk_property_area CHECK (area > 0)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS property_auction.auction (
    id BIGINT NOT NULL AUTO_INCREMENT,
    property_id BIGINT NOT NULL,
    start_price BIGINT NOT NULL,
    step BIGINT NOT NULL,
    start_at DATETIME(6) NOT NULL,
    end_at DATETIME(6) NOT NULL,
    original_end_at DATETIME(6),
    status ENUM('PENDING', 'REJECTED', 'APPROVED', 'SOLD', 'UNSOLD', 'WITHDRAWN') NOT NULL,
    reject_reason VARCHAR(1000),
    current_price BIGINT,
    leader_id BIGINT,
    PRIMARY KEY (id),
    UNIQUE KEY uq_auction_property (property_id),
    KEY ix_auction_due (status, end_at, id),
    CONSTRAINT fk_auction_property FOREIGN KEY (property_id) REFERENCES property (id),
    CONSTRAINT fk_auction_leader FOREIGN KEY (leader_id) REFERENCES app_user (id),
    CONSTRAINT chk_auction_prices CHECK (start_price > 0 AND step > 0),
    CONSTRAINT chk_auction_times CHECK (start_at < end_at),
    CONSTRAINT chk_auction_leader CHECK (
        (current_price IS NULL AND leader_id IS NULL) OR
        (current_price IS NOT NULL AND leader_id IS NOT NULL AND current_price >= start_price)
    )
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS property_auction.bid (
    id BIGINT NOT NULL AUTO_INCREMENT,
    auction_id BIGINT NOT NULL,
    bidder_id BIGINT NOT NULL,
    amount BIGINT NOT NULL,
    accepted_at DATETIME(6) NOT NULL,
    extended BOOLEAN NOT NULL DEFAULT FALSE,
    receipt_end_at DATETIME(6) NULL,
    PRIMARY KEY (id),
    KEY ix_bid_history (auction_id, id),
    CONSTRAINT fk_bid_auction FOREIGN KEY (auction_id) REFERENCES auction (id),
    CONSTRAINT fk_bid_bidder FOREIGN KEY (bidder_id) REFERENCES app_user (id),
    CONSTRAINT chk_bid_amount CHECK (amount > 0)
) ENGINE=InnoDB;
