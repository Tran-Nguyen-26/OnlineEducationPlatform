package com.oep.corelms.dto.admin;

import com.oep.coremodel.enums.BloomLevel;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CreateLearningOutcomeRequest(
        @NotBlank @Size(max = 32) String code,
        @NotBlank @Size(max = 255) String title,
        String description,
        @NotNull BloomLevel bloomLevel,
        Integer position) {
}
