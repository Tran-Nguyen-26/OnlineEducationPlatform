package com.oep.corelms.dto.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Size;

public record VerifyEmailRequest(
        @Email String email,
        @Size(min = 6, max = 12) String otp,
        @Size(max = 255) String token) {
}
