package com.example.propertyauction.auction.persistence;

import com.example.propertyauction.auction.AuctionStatus;
import com.example.propertyauction.auction.AuctionTerms;
import com.example.propertyauction.common.persistence.GeneratedId;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface AuctionMapper {
    @Insert("""
            INSERT INTO auction (property_id, start_price, step, start_at, end_at, status)
            VALUES (#{listingId}, #{terms.startPrice}, #{terms.step}, #{terms.startAt}, #{terms.endAt}, 'PENDING')
            """)
    @Options(useGeneratedKeys = true, keyProperty = "generated.id", keyColumn = "id")
    void insert(@Param("generated") GeneratedId generated, @Param("listingId") long listingId,
                @Param("terms") AuctionTerms terms);

    @Select("""
            SELECT id, start_price AS startPrice, step, start_at AS startAt, end_at AS endAt, status,
                   current_price AS currentPrice, leader_id AS leaderId
            FROM auction
            WHERE id = #{auctionId}
            FOR UPDATE
            """)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    AuctionState lockById(@Param("auctionId") long auctionId);

    @Update("""
            UPDATE auction
            SET start_price = #{terms.startPrice}, step = #{terms.step},
                start_at = #{terms.startAt}, end_at = #{terms.endAt}, status = 'PENDING', reject_reason = NULL
            WHERE id = #{auctionId}
            """)
    void resubmit(@Param("auctionId") long auctionId, @Param("terms") AuctionTerms terms);

    @Update("""
            UPDATE auction SET status = #{status}, reject_reason = #{reason,jdbcType=VARCHAR}
            WHERE id = #{auctionId}
            """)
    void recordReview(@Param("auctionId") long auctionId, @Param("status") AuctionStatus status,
                      @Param("reason") String reason);

    @Update("UPDATE auction_catalog_revision SET revision = UUID() WHERE id = 1")
    int advanceCatalogRevision();

    @Update("""
            UPDATE auction SET current_price = #{amount}, leader_id = #{bidderId}
            WHERE id = #{auctionId}
            """)
    int updateLeader(@Param("auctionId") long auctionId, @Param("amount") long amount,
                     @Param("bidderId") long bidderId);

    @Select("""
            SELECT id FROM auction
            WHERE status = 'APPROVED' AND end_at <= NOW(6)
            ORDER BY end_at, id
            """)
    List<Long> findDueIds();

    @Update("UPDATE auction SET status = #{status} WHERE id = #{auctionId}")
    int recordClose(@Param("auctionId") long auctionId, @Param("status") AuctionStatus status);
}
