package com.oep.corelms.dto.admin;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

public record RubricCriterionRequest(
        @NotBlank @Size(max = 255) String title,
        String description,
        @NotNull @DecimalMin("0.01") @DecimalMax("9999.99") BigDecimal maxPoints) {
}
