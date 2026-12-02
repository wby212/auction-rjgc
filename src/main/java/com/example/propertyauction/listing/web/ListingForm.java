package com.example.propertyauction.listing.web;

import com.example.propertyauction.common.web.StrictJsonNumbers;
import com.example.propertyauction.common.web.StrictStringDeserializer;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import tools.jackson.databind.annotation.JsonDeserialize;

public record ListingForm(
        @JsonDeserialize(using = StrictStringDeserializer.class)
        @NotBlank(message = "房源标题不能为空") @Size(max = 255, message = "房源标题最多 255 个字符") String title,
        @JsonDeserialize(using = StrictStringDeserializer.class)
        @NotBlank(message = "地址不能为空") @Size(max = 512, message = "地址最多 512 个字符") String address,
        @JsonDeserialize(using = StrictStringDeserializer.class)
        @Size(max = 128, message = "小区名称最多 128 个字符") String community,
        @JsonDeserialize(using = StrictJsonNumbers.DecimalValue.class)
        @NotNull(message = "建筑面积不能为空") @Positive(message = "建筑面积必须为正数")
        @Digits(integer = 35, fraction = 30, message = "建筑面积超出支持的精度") BigDecimal area,
        @JsonDeserialize(using = StrictStringDeserializer.class)
        @NotBlank(message = "户型不能为空") @Size(max = 128, message = "户型最多 128 个字符") String layout,
        @JsonDeserialize(using = StrictStringDeserializer.class)
        @Size(max = 2048, message = "图片地址最多 2048 个字符") String imageUrl,
        @JsonDeserialize(using = StrictJsonNumbers.LongValue.class)
        @NotNull(message = "起拍价不能为空") @Positive(message = "起拍价必须为正整数元") Long startPrice,
        @JsonDeserialize(using = StrictJsonNumbers.LongValue.class)
        @NotNull(message = "加价步长不能为空") @Positive(message = "加价步长必须为正整数元") Long step,
        @JsonDeserialize(using = StrictStringDeserializer.class)
        @NotBlank(message = "开始时间不能为空") String startAt,
        @JsonDeserialize(using = StrictStringDeserializer.class)
        @NotBlank(message = "截止时间不能为空") String endAt) {

    public ListingForm {
        title = title == null ? null : title.strip();
        address = address == null ? null : address.strip();
        community = community == null || community.isBlank() ? null : community.strip();
        layout = layout == null ? null : layout.strip();
    }
}
