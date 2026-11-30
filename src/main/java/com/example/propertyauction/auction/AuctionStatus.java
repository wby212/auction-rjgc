package com.example.propertyauction.auction;

import java.time.LocalDateTime;

public enum AuctionStatus {
    PENDING, REJECTED, APPROVED, SOLD, UNSOLD;

    public Phase phaseAt(LocalDateTime start, LocalDateTime end, LocalDateTime now) {
        if (this != APPROVED) {
            return Phase.valueOf(name());
        }
        if (now.isBefore(start)) {
            return Phase.UPCOMING;
        }
        return now.isBefore(end) ? Phase.OPEN : Phase.CLOSING;
    }

    public enum Phase {
        PENDING, REJECTED, UPCOMING, OPEN, CLOSING, SOLD, UNSOLD
    }
}
