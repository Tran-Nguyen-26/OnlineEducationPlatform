package com.oep.corelms.dto.admin;

import jakarta.validation.constraints.Size;

import java.util.UUID;

public record UpdateLessonContentRequest(
        @Size(max = 255) String title,
        int position,
        String textContent,
        String externalUrl,
        UUID learningOutcomeId) {

    public UpdateLessonContentRequest(String title, int position, String textContent, String externalUrl) {
        this(title, position, textContent, externalUrl, null);
    }
}
