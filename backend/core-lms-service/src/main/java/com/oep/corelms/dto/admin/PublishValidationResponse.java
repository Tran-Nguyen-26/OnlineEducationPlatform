package com.oep.corelms.dto.admin;

import java.util.List;

public record PublishValidationResponse(
        boolean valid,
        boolean canPublish,
        List<PublishValidationItem> items,
        List<PublishValidationItem> errors,
        List<PublishValidationItem> warnings) {
}
