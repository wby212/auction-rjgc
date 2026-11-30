-- Local course demo account. Run after schema.sql.
INSERT INTO property_auction.app_user (username, password_hash, role)
VALUES ('buyer_a', '$2b$12$5nRKbM3UxB4AXsHqCsjvLeoTXwED9C4Xxvugrp/qhgyrYyq1GxUuW', 'BIDDER')
ON DUPLICATE KEY UPDATE id = app_user.id;
