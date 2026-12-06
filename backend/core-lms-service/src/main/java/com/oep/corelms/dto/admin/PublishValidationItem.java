package com.oep.corelms.dto.admin;

import java.util.UUID;

public record PublishValidationItem(
        String code,
        String severity,
        String message,
        String targetType,
        UUID targetId) {
}
