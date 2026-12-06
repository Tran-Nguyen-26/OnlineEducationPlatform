package com.oep.corelms.dto.student;

import com.oep.coremodel.entity.enrollment.CourseSurvey;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.UUID;

public final class CourseSurveyDtos {
    private CourseSurveyDtos() {}

    public record CourseSurveyRequest(
            @NotNull @Min(1) @Max(5) Integer csatScore,
            @NotNull @Min(0) @Max(10) Integer npsScore,
            @Size(max = 1000) String comment) {}

    public record SurveyDto(
            UUID id,
            int csatScore,
            int npsScore,
            String comment,
            Instant submittedAt) {
        public static SurveyDto from(CourseSurvey s) {
            return new SurveyDto(s.getId(), s.getCsatScore(), s.getNpsScore(), s.getComment(), s.getSubmittedAt());
        }
    }

    public record CourseSurveyMeResponse(
            boolean submitted,
            boolean eligible,
            SurveyDto survey) {}

    public record CourseSurveySubmitResponse(
            SurveyDto survey,
            boolean completedNow,
            String certificateNumber) {}
}
