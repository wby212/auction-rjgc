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
            INSERT INTO bid (auction_id, bidder_id, amount, accepted_at)
            VALUES (#{auctionId}, #{bidderId}, #{amount}, #{acceptedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "generated.id", keyColumn = "id")
    void insert(@Param("generated") GeneratedId generated, @Param("auctionId") long auctionId,
                @Param("bidderId") long bidderId, @Param("amount") long amount,
                @Param("acceptedAt") LocalDateTime acceptedAt);

    @Select("""
            SELECT b.id AS bidId, b.bidder_id AS bidderId, u.username AS bidderName, b.amount,
                   b.accepted_at AS acceptedAt
            FROM bid b
            JOIN app_user u ON u.id = b.bidder_id
            WHERE b.auction_id = #{auctionId} AND b.bidder_id = #{bidderId} AND b.amount = #{amount}
            """)
    HistoryRow findAccepted(@Param("auctionId") long auctionId, @Param("bidderId") long bidderId,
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

    record HistoryRow(long bidId, long bidderId, String bidderName, long amount, LocalDateTime acceptedAt) {
    }
}
