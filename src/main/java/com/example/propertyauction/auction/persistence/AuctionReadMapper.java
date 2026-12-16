package com.example.propertyauction.auction.persistence;

import com.example.propertyauction.auction.AuctionSearch;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface AuctionReadMapper {
    String SNAPSHOT = """
            SELECT a.id AS auctionId, p.id AS listingId, p.seller_id AS sellerId, s.username AS sellerName,
                   p.title, p.address, p.community, p.area,
                   p.layout, p.image_url AS imageUrl, a.start_price AS startPrice, a.step,
                   a.start_at AS startAt, a.end_at AS endAt, a.status, a.reject_reason AS rejectReason,
                   a.current_price AS currentPrice, a.leader_id AS leaderId, u.username AS leaderName,
                   NOW(6) AS serverTime
            FROM auction a
            JOIN property p ON p.id = a.property_id
            JOIN app_user s ON s.id = p.seller_id
            LEFT JOIN app_user u ON u.id = a.leader_id
            """;

    String MATCH_FILTERS = """
            <foreach collection="search.terms" item="term">
                AND (LOCATE(#{term}, p.title) > 0 OR LOCATE(#{term}, p.address) > 0 OR LOCATE(#{term}, p.layout) > 0
                    OR LOCATE(#{term}, p.community) > 0)
            </foreach>
            <if test="search.title != null">AND LOCATE(#{search.title}, p.title) > 0</if>
            <if test="search.community != null">AND LOCATE(#{search.community}, p.community) > 0</if>
            <if test="search.address != null">AND LOCATE(#{search.address}, p.address) > 0</if>
            <if test="search.layout != null">AND LOCATE(#{search.layout}, p.layout) > 0</if>
            <if test="search.minArea != null">AND p.area &gt;= #{search.minArea}</if>
            <if test="search.maxArea != null">AND p.area &lt;= #{search.maxArea}</if>
            """;

    @Select("<script>" + SNAPSHOT + "WHERE p.seller_id = #{sellerId}" + MATCH_FILTERS + "ORDER BY p.id DESC</script>")
    List<AuctionSnapshot> findBySeller(@Param("sellerId") long sellerId, @Param("search") AuctionSearch search);

    @Select("<script>" + SNAPSHOT + "WHERE a.status = 'PENDING'" + MATCH_FILTERS + "ORDER BY a.id ASC</script>")
    List<AuctionSnapshot> findPending(@Param("search") AuctionSearch search);

    String VISIBLE = "WHERE a.status IN ('APPROVED', 'SOLD', 'UNSOLD')";
    String CATALOG_ORDER = " ORDER BY a.start_at DESC, a.id DESC";

    @Select("<script>" + SNAPSHOT + VISIBLE + MATCH_FILTERS + CATALOG_ORDER + "</script>")
    List<AuctionSnapshot> findVisible(@Param("search") AuctionSearch search);

    @Select("<script>" + SNAPSHOT + VISIBLE + """
             AND a.id IN
             <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            """ + CATALOG_ORDER + "</script>")
    List<AuctionSnapshot> findVisibleByIds(@Param("ids") List<Long> ids);

    @Select("SELECT revision FROM auction_catalog_revision WHERE id = 1")
    String catalogRevision();

    @Select(SNAPSHOT + VISIBLE + " AND a.id = #{auctionId}")
    AuctionSnapshot findVisibleById(@Param("auctionId") long auctionId);
}
