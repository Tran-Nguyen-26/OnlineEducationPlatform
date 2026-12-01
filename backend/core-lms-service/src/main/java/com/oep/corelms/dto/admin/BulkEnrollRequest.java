package com.oep.corelms.dto.admin;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

public record BulkEnrollRequest(
        @NotNull UUID inviteCodeId,
        @NotEmpty @Size(max = 500) List<@NotBlank @Email String> emails) {
}
