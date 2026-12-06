package com.oep.corelms.dto.admin;

import com.oep.coremodel.enums.BloomLevel;
import com.oep.coremodel.enums.ContentType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

public record ImportStructureRequest(
        @Valid List<LearningOutcomeItem> learningOutcomes,
        @NotNull @NotEmpty @Valid List<ModuleItem> modules) {

    public record LearningOutcomeItem(
            @NotBlank @Size(max = 32) String code,
            @NotBlank @Size(max = 255) String title,
            String description,
            @NotNull BloomLevel bloomLevel,
            Integer position) {
    }

    public record ModuleItem(
            @NotBlank @Size(max = 255) String title,
            String description,
            Integer position,
            @Valid List<LessonItem> lessons) {
    }

    public record LessonItem(
            @NotBlank @Size(max = 255) String title,
            String description,
            Integer position,
            Boolean required,
            String learningOutcomeCode,
            @Valid List<ContentItem> contents) {
    }

    public record ContentItem(
            @NotNull ContentType contentType,
            @Size(max = 255) String title,
            Integer position,
            String textContent,
            String externalUrl,
            String learningOutcomeCode) {
    }
}
