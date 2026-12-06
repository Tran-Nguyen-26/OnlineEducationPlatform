package com.oep.corelms.dto.admin;

import com.oep.coremodel.enums.InviteCodeType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.time.Instant;

public record BatchInviteCodeRequest(
        @Min(1) @Max(500) int count,
        @NotNull InviteCodeType codeType,
        Instant expiresAt,
        @Positive Integer maxUses,
        Integer extensionDays) {
}
