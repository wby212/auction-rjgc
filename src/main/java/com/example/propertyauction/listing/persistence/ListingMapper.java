package com.example.propertyauction.listing.persistence;

import com.example.propertyauction.common.persistence.GeneratedId;
import com.example.propertyauction.listing.web.ListingForm;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface ListingMapper {
    @Insert("""
            INSERT INTO property (seller_id, title, address, community, area, layout, image_url)
            VALUES (#{sellerId}, #{form.title}, #{form.address}, #{form.community,jdbcType=VARCHAR}, #{form.area}, #{form.layout},
                    #{form.imageUrl,jdbcType=VARCHAR})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "generated.id", keyColumn = "id")
    void insert(@Param("generated") GeneratedId generated, @Param("sellerId") long sellerId,
                @Param("form") ListingForm form);

    @Select("""
            SELECT a.id AS auctionId, p.seller_id AS sellerId
            FROM property p JOIN auction a ON a.property_id = p.id
            WHERE p.id = #{listingId}
            """)
    Ownership findOwnership(@Param("listingId") long listingId);

    @Update("""
            UPDATE property
            SET title = #{form.title}, address = #{form.address}, community = #{form.community,jdbcType=VARCHAR}, area = #{form.area},
                layout = #{form.layout}, image_url = #{form.imageUrl,jdbcType=VARCHAR}
            WHERE id = #{listingId}
            """)
    void update(@Param("listingId") long listingId, @Param("form") ListingForm form);

    record Ownership(long auctionId, long sellerId) {
    }
}
