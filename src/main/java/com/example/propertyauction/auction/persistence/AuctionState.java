package com.example.propertyauction.auction.persistence;

import com.example.propertyauction.auction.AuctionStatus;
import java.time.LocalDateTime;

public record AuctionState(long id, long startPrice, long step, LocalDateTime startAt, LocalDateTime endAt,
                           AuctionStatus status, Long currentPrice, Long leaderId) {
}
