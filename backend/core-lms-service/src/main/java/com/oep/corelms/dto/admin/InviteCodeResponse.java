package com.oep.corelms.dto.admin;

import com.oep.coremodel.entity.registration.CourseInviteCode;
import com.oep.coremodel.enums.InviteCodeType;

import java.time.Instant;
import java.util.UUID;

public record InviteCodeResponse(
        UUID id,
        String code,
        Instant expiresAt,
        boolean active,
        Instant createdAt,
        Integer maxUses,
        int usedCount,
        InviteCodeType codeType,
        Integer extensionDays,
        UUID batchId,
        Instant revokedAt,
        String revokedReason,
        UUID reissuedFromId) {
    public static InviteCodeResponse from(CourseInviteCode code) {
        return new InviteCodeResponse(
                code.getId(),
                code.getCode(),
                code.getExpiresAt(),
                code.isActive(),
                code.getCreatedAt(),
                code.getMaxUses(),
                code.getUsedCount(),
                code.getCodeType(),
                code.getExtensionDays(),
                code.getBatchId(),
                code.getRevokedAt(),
                code.getRevokedReason(),
                code.getReissuedFromId());
    }
}
