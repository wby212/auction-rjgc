package com.example.propertyauction.auction;

import com.example.propertyauction.common.web.ApiException;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;

public final class AuctionTime {
    private static final ZoneOffset BEIJING = ZoneOffset.ofHours(8);

    private AuctionTime() {
    }

    public static LocalDateTime parse(String value, String field) {
        LocalDateTime localTime;
        try {
            localTime = OffsetDateTime.parse(value).withOffsetSameInstant(BEIJING)
                    .toLocalDateTime().truncatedTo(ChronoUnit.MICROS);
        } catch (DateTimeException exception) {
            throw ApiException.invalid(field, "时间必须为带时区偏移的 ISO 8601 字符串");
        }
        if (localTime.getYear() < 1000 || localTime.getYear() > 9999) {
            throw ApiException.invalid(field, "时间超出数据库支持的范围");
        }
        return localTime;
    }

    public static String format(LocalDateTime value) {
        return DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(value.atOffset(BEIJING));
    }
}
