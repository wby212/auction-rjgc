package com.example.propertyauction.auction.persistence;

import com.example.propertyauction.auction.AuctionStatus;
import java.math.BigDecimal;
import java.time.LocalDateTime;

public record AuctionSnapshot(long auctionId, long listingId, long sellerId, String sellerName,
                              String title, String address, String community,
                              BigDecimal area, String layout, String imageUrl, long startPrice, long step,
                              LocalDateTime startAt, LocalDateTime endAt, AuctionStatus status, String rejectReason,
                              Long currentPrice, Long leaderId, String leaderName, LocalDateTime serverTime) {

    public AuctionSnapshot {
        area = area.stripTrailingZeros();
    }

    public AuctionStatus.Phase phase() {
        return status.phaseAt(startAt, endAt, serverTime);
    }

    public Leader leader() {
        return leaderId == null ? null : new Leader(leaderId, leaderName);
    }

    public Result result() {
        return switch (status) {
            case SOLD -> new Result(status, leader(), currentPrice);
            case UNSOLD -> new Result(status, null, null);
            default -> null;
        };
    }

    public record Leader(long userId, String displayName) {
    }

    public record Result(AuctionStatus outcome, Leader winner, Long finalPrice) {
    }
}
