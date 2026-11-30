package com.example.propertyauction.auth.web;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

public class StrictStringDeserializer extends ValueDeserializer<String>{
    @Override 
    public String deserialize(JsonParser parser, DeserializationContext context) {//jackson在处理键值对时能把parser定位到处理的位置，可以通过parser获取信息
        if (parser.hasToken(JsonToken.VALUE_STRING)) {
            return parser.getString();
        }
        return context.reportInputMismatch(String.class, "必须是字符串");//抛出异常
    }
}
