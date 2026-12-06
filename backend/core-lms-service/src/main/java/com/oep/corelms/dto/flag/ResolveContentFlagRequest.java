package com.oep.corelms.dto.flag;

import com.oep.coremodel.enums.ContentFlagStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record ResolveContentFlagRequest(
        @NotNull ContentFlagStatus status,
        @Size(max = 2000) String resolutionNote,
        Long version) {
}
