package com.example.propertyauction.auction.persistence;

import com.example.propertyauction.common.persistence.GeneratedId;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface BidMapper {
    @Insert("""
            INSERT INTO bid (auction_id, bidder_id, amount, accepted_at, receipt_end_at, extended)
            VALUES (#{auctionId}, #{bidderId}, #{amount}, #{acceptedAt}, #{endAt}, #{extended})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "generated.id", keyColumn = "id")
    void insert(@Param("generated") GeneratedId generated, @Param("auctionId") long auctionId,
                @Param("bidderId") long bidderId, @Param("amount") long amount,
                @Param("acceptedAt") LocalDateTime acceptedAt, @Param("endAt") LocalDateTime endAt,
                @Param("extended") boolean extended);

    @Select("""
            SELECT b.id AS bidId, u.username AS bidderName, b.accepted_at AS acceptedAt,
                   COALESCE(b.receipt_end_at, a.original_end_at, a.end_at) AS receiptEndAt, b.extended
            FROM bid b
            JOIN auction a ON a.id = b.auction_id
            JOIN app_user u ON u.id = b.bidder_id
            WHERE b.auction_id = #{auctionId} AND b.bidder_id = #{bidderId} AND b.amount = #{amount}
            """)
    ReceiptRow findAccepted(@Param("auctionId") long auctionId, @Param("bidderId") long bidderId,
                            @Param("amount") long amount);

    @Select("""
            SELECT b.id AS bidId, b.bidder_id AS bidderId, u.username AS bidderName, b.amount,
                   b.accepted_at AS acceptedAt
            FROM bid b
            JOIN app_user u ON u.id = b.bidder_id
            WHERE b.auction_id = #{auctionId}
            ORDER BY b.id ASC
            """)
    List<HistoryRow> history(@Param("auctionId") long auctionId);

    record ReceiptRow(long bidId, String bidderName, LocalDateTime acceptedAt, LocalDateTime receiptEndAt, boolean extended) {
    }

    record HistoryRow(long bidId, long bidderId, String bidderName, long amount, LocalDateTime acceptedAt) {
    }
}
