package com.example.propertyauction.auth.web;

import jakarta.validation.constraints.NotEmpty;
import tools.jackson.databind.annotation.JsonDeserialize;

public record LoginRequest(@JsonDeserialize (using = StrictStringDeserializer.class)@NotEmpty (message = "名字不能为空") String username,
                                @JsonDeserialize (using = StrictStringDeserializer.class) @NotEmpty (message = "密码不能为空") String password) {

}
