package com.oep.corelms.dto.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record DormantReactivateRequest(
        @Email @NotBlank String email,
        @NotBlank @Size(min = 6, max = 12) String otp) {
}
