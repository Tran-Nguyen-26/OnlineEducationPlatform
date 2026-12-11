package com.oep.corelms.dto.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

public record LoginRequest(
        @Email @NotBlank String email,
        @NotBlank String password,
        String deviceId,
        Boolean confirmExamHandover) {

    public LoginRequest(String email, String password) {
        this(email, password, null, null);
    }
}
