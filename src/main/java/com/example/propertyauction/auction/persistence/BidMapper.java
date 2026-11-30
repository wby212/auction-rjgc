package com.example.propertyauction.auction.persistence;

import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface BidMapper {
    @Select("""
            SELECT b.id AS bidId, b.bidder_id AS bidderId, u.username AS bidderName, b.amount,
                   b.accepted_at AS acceptedAt
            FROM bid b
            JOIN app_user u ON u.id = b.bidder_id
            WHERE b.auction_id = #{auctionId}
            ORDER BY b.id ASC
            """)
    List<HistoryRow> history(@Param("auctionId") long auctionId);

    record HistoryRow(long bidId, long bidderId, String bidderName, long amount, LocalDateTime acceptedAt) {
    }
}
