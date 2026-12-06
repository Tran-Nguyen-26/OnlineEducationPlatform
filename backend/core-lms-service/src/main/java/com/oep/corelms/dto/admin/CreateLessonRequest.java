package com.oep.corelms.dto.admin;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record CreateLessonRequest(
        @NotBlank @Size(max = 255) String title,
        String description,
        int position,
        boolean required,
        UUID learningOutcomeId) {

    public CreateLessonRequest(String title, String description, int position, boolean required) {
        this(title, description, position, required, null);
    }
}
