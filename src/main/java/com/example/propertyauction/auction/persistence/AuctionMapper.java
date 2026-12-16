package com.example.propertyauction.auction.persistence;

import com.example.propertyauction.auction.AuctionStatus;
import com.example.propertyauction.auction.AuctionTerms;
import com.example.propertyauction.common.persistence.GeneratedId;
import java.time.LocalDateTime;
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
                   current_price AS currentPrice, leader_id AS leaderId, original_end_at AS originalEndAt
            FROM auction
            WHERE id = #{auctionId}
            FOR UPDATE
            """)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    AuctionState lockById(@Param("auctionId") long auctionId);

    /** 不加锁读取，供并发方案 B（乐观）与方案 0（无锁对照）使用。 */
    @Select("""
            SELECT id, start_price AS startPrice, step, start_at AS startAt, end_at AS endAt, status,
                   current_price AS currentPrice, leader_id AS leaderId, original_end_at AS originalEndAt
            FROM auction
            WHERE id = #{auctionId}
            """)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    AuctionState findById(@Param("auctionId") long auctionId);

    @Update("""
            UPDATE auction
            SET start_price = #{terms.startPrice}, step = #{terms.step},
                start_at = #{terms.startAt}, end_at = #{terms.endAt}, original_end_at = NULL,
                status = 'PENDING', reject_reason = NULL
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
            UPDATE auction SET current_price = #{amount}, leader_id = #{bidderId},
                original_end_at = IF(#{endAt} > end_at, COALESCE(original_end_at, end_at), original_end_at),
                end_at = #{endAt}
            WHERE id = #{auctionId}
            """)
    // 注意：MySQL 按从左到右执行 SET，original_end_at 必须写在 end_at 之前，才能记下顺延前的旧值。
    int updateLeader(@Param("auctionId") long auctionId, @Param("amount") long amount,
                     @Param("bidderId") long bidderId, @Param("endAt") LocalDateTime endAt);

    /**
     * 方案 B 的比较并交换（CAS）：只有当前价仍是读取时的值、场次仍在竞价中时才写入。
     * 当前价严格递增，不会出现 ABA，因此无需额外的版本号列。返回 0 表示被别人抢先。
     */
    @Update("""
            UPDATE auction SET current_price = #{amount}, leader_id = #{bidderId},
                original_end_at = IF(#{endAt} > end_at, COALESCE(original_end_at, end_at), original_end_at),
                end_at = #{endAt}
            WHERE id = #{auctionId} AND status = 'APPROVED' AND end_at > NOW(6)
              AND current_price <=> #{expectedPrice,jdbcType=BIGINT}
            """)
    int updateLeaderIfUnchanged(@Param("auctionId") long auctionId, @Param("amount") long amount,
                                @Param("bidderId") long bidderId, @Param("endAt") LocalDateTime endAt,
                                @Param("expectedPrice") Long expectedPrice);

    @Select("""
            SELECT id FROM auction
            WHERE status = 'APPROVED' AND end_at <= NOW(6)
            ORDER BY end_at, id
            """)
    List<Long> findDueIds();

    @Update("UPDATE auction SET status = #{status} WHERE id = #{auctionId}")
    int recordClose(@Param("auctionId") long auctionId, @Param("status") AuctionStatus status);
}
