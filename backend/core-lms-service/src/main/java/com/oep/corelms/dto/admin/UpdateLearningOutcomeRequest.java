package com.oep.corelms.dto.admin;

import com.oep.coremodel.enums.BloomLevel;
import jakarta.validation.constraints.Size;

public record UpdateLearningOutcomeRequest(
        @Size(max = 32) String code,
        @Size(max = 255) String title,
        String description,
        BloomLevel bloomLevel,
        Integer position) {
}
