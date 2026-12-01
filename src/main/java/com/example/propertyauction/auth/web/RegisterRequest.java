package com.example.propertyauction.auth.web;

import com.example.propertyauction.common.web.StrictStringDeserializer;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.annotation.JsonDeserialize;

public record RegisterRequest(
        @JsonDeserialize(using = StrictStringDeserializer.class)
        @NotBlank(message = "用户名不能为空")
        @Size(max = 64) String username,
        @JsonDeserialize(using = StrictStringDeserializer.class)
        @NotBlank(message = "密码不能为空") String password,
        @JsonDeserialize(using = StrictStringDeserializer.class) String role) {
    public RegisterRequest {
        if (username != null) {
            username = username.strip();
        }
    }
}
