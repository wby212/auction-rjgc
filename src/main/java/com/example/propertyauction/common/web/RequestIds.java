package com.example.propertyauction.common.web;

public final class RequestIds {
    private RequestIds() {
    }

    public static long requirePositive(long id, String field) {
        if (id <= 0) {
            throw ApiException.invalid(field, "ID 必须为正整数");
        }
        return id;
    }
}
