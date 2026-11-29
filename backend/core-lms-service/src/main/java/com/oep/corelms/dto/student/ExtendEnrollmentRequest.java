package com.oep.corelms.dto.student;

import jakarta.validation.constraints.NotBlank;

public record ExtendEnrollmentRequest(@NotBlank String code) {
}
