package com.example.propertyauction.auction;

import com.example.propertyauction.common.web.ApiException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

public record AuctionSearch(List<String> terms, String title, String community, String address, String layout,
                            BigDecimal minArea, BigDecimal maxArea) {
    private static final Pattern WHITESPACE = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);

    public static AuctionSearch from(Map<String, String> query) {
        var minArea = readArea(query.get("minArea"), "minArea");
        var maxArea = readArea(query.get("maxArea"), "maxArea");
        if (minArea != null && maxArea != null && minArea.compareTo(maxArea) > 0) {
            throw ApiException.invalid("maxArea", "最大面积不能小于最小面积");
        }
        return new AuctionSearch(terms(query.get("keyword")), text(query.get("title")), text(query.get("community")),
                text(query.get("address")), text(query.get("layout")), minArea, maxArea);
    }

    private static List<String> terms(String keyword) {
        if (keyword == null) {
            return List.of();
        }
        return WHITESPACE.splitAsStream(keyword).filter(term -> !term.isEmpty()).distinct().sorted().toList();
    }

    private static String text(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static BigDecimal readArea(String raw, String field) {
        String value = text(raw);
        if (value == null) {
            return null;
        }
        try {
            var area = new BigDecimal(value).stripTrailingZeros();
            if (area.signum() > 0 && (long) area.precision() - area.scale() <= 35 && area.scale() <= 30) {
                return area;
            }
        } catch (IllegalArgumentException | ArithmeticException ignored) {
            // Malformed or unrepresentable decimal.
        }
        throw ApiException.invalid(field, "面积必须为有效范围内的正数");
    }
}
