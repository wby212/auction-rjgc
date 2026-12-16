package com.example.propertyauction.auction.persistence;

import com.example.propertyauction.auction.AuctionStatus;
import java.time.LocalDateTime;

/**
 * 出价与落槌使用的场次状态。originalEndAt 为首次延时竞价前的原定截止时间，从未顺延过时为 null。
 */
public record AuctionState(long id, long startPrice, long step, LocalDateTime startAt, LocalDateTime endAt,
                           AuctionStatus status, Long currentPrice, Long leaderId, LocalDateTime originalEndAt) {
}
