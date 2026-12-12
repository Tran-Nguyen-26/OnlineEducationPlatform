package com.oep.corelms.dto.admin;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Admin request payload for revoking an issued Open Badge 3.0 certificate. */
public record RevokeCertificateRequest(
        @NotBlank @Size(max = 500) String reason) {
}
