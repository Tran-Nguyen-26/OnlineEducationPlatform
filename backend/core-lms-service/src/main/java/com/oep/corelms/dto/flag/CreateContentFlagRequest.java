package com.oep.corelms.dto.flag;

import com.oep.coremodel.enums.ContentFlagCategory;
import com.oep.coremodel.enums.ContentFlagTargetType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record CreateContentFlagRequest(
        @NotNull ContentFlagTargetType targetType,
        @NotNull UUID targetId,
        @NotNull ContentFlagCategory category,
        @NotBlank @Size(max = 2000) String description) {
}
