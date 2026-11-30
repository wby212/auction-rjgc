package com.example.propertyauction.auction.persistence;

import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface AuctionReadMapper {
    String SNAPSHOT = """
            SELECT a.id AS auctionId, p.id AS listingId, p.seller_id AS sellerId, p.title, p.address, p.area,
                   p.layout, p.image_url AS imageUrl, a.start_price AS startPrice, a.step,
                   a.start_at AS startAt, a.end_at AS endAt, a.status, a.reject_reason AS rejectReason,
                   a.current_price AS currentPrice, a.leader_id AS leaderId, u.username AS leaderName,
                   NOW(6) AS serverTime
            FROM auction a
            JOIN property p ON p.id = a.property_id
            LEFT JOIN app_user u ON u.id = a.leader_id
            """;

    @Select(SNAPSHOT + "WHERE p.seller_id = #{sellerId} ORDER BY p.id DESC")
    List<AuctionSnapshot> findBySeller(@Param("sellerId") long sellerId);

    @Select(SNAPSHOT + "WHERE a.status = 'PENDING' ORDER BY a.id ASC")
    List<AuctionSnapshot> findPending();

    String VISIBLE = "WHERE a.status IN ('APPROVED', 'SOLD', 'UNSOLD')";

    @Select(SNAPSHOT + VISIBLE + " ORDER BY a.start_at DESC, a.id DESC")
    List<AuctionSnapshot> findVisible();

    @Select(SNAPSHOT + VISIBLE + " AND a.id = #{auctionId}")
    AuctionSnapshot findVisibleById(@Param("auctionId") long auctionId);
}
