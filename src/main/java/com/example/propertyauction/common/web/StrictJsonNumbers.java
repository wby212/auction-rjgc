package com.example.propertyauction.common.web;

import java.math.BigDecimal;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

public final class StrictJsonNumbers {
    private StrictJsonNumbers() {
    }

    public static class LongValue extends ValueDeserializer<Long> {
        @Override
        public Long deserialize(JsonParser parser, DeserializationContext context) {
            if (parser.hasToken(JsonToken.VALUE_NUMBER_INT)) {
                var value = parser.getBigIntegerValue();
                if (value.bitLength() <= 63) {
                    return value.longValue();
                }
            }
            return context.reportInputMismatch(Long.class, "必须是有效范围内的整数");
        }
    }

    public static class DecimalValue extends ValueDeserializer<BigDecimal> {
        @Override
        public BigDecimal deserialize(JsonParser parser, DeserializationContext context) {
            if (parser.hasToken(JsonToken.VALUE_NUMBER_INT) || parser.hasToken(JsonToken.VALUE_NUMBER_FLOAT)) {
                return parser.getDecimalValue().stripTrailingZeros();
            }
            return context.reportInputMismatch(BigDecimal.class, "必须是数字");
        }
    }
}
