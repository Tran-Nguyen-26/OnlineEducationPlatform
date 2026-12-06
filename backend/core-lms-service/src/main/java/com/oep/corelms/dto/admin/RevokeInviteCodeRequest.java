package com.oep.corelms.dto.admin;

import jakarta.validation.constraints.Size;

public record RevokeInviteCodeRequest(@Size(max = 255) String reason) {
}
