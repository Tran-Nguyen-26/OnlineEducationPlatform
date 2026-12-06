package com.oep.corelms.dto.auth;

import java.util.UUID;

public record RegisterResponse(
        UUID userId,
        String email,
        String accountStatus,
        long verificationExpiresInSeconds,
        long resendCooldownSeconds) {
}
