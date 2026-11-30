package com.example.propertyauction.auction;

import java.time.LocalDateTime;

public record AuctionTerms(long startPrice, long step, LocalDateTime startAt, LocalDateTime endAt) {
}
