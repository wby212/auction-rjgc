-- Local course demo accounts. Run after schema.sql.
INSERT INTO property_auction.app_user (username, password_hash, role)
VALUES
    ('buyer_a', '$2b$12$5nRKbM3UxB4AXsHqCsjvLeoTXwED9C4Xxvugrp/qhgyrYyq1GxUuW', 'BIDDER'),
    ('seller_demo', '$2b$12$ndmXYnCE.lYAw43Y.7FrF.VFQ.6xB7oUpo6rXc3UTiyPnecXHtyLi', 'SELLER'),
    ('reviewer_demo', '$2b$12$UjF1zhW4ox2JP69Xs/WXXuF5ynA1Dc7IGKw7AjV14LmILm3Fn4K6K', 'REVIEWER'),
    ('buyer_b', '$2b$12$LCTp2gTdBDl/uB9wuxBMue9/fc6lvabUNxecFU1kGjL4F.ovQm26y', 'BIDDER')
ON DUPLICATE KEY UPDATE id = app_user.id;
