package com.oep.corelms.dto.social;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

import java.util.UUID;

public record PostMessageRequest(@NotBlank String content, UUID lessonId, @Min(0) Integer videoTimestampSeconds) {
    public PostMessageRequest(String content, UUID lessonId) {
        this(content, lessonId, null);
    }
}
