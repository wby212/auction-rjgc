package com.example.propertyauction.listing.web;

import com.example.propertyauction.common.web.StrictStringDeserializer;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.annotation.JsonDeserialize;

public record ReviewForm(
        @JsonDeserialize(using = StrictStringDeserializer.class)
        @NotBlank(message = "审核决定不能为空") String decision,
        @JsonDeserialize(using = StrictStringDeserializer.class)
        @Size(max = 1000, message = "驳回原因最多 1000 个字符") String reason) {

    public ReviewForm {
        reason = reason == null ? null : reason.strip();
    }
}
