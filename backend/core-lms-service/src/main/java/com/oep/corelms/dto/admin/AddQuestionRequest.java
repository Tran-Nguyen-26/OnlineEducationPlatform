package com.oep.corelms.dto.admin;

import com.oep.coremodel.enums.BloomLevel;
import com.oep.coremodel.enums.QuestionType;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public record AddQuestionRequest(
        @NotNull QuestionType questionType,
        @NotBlank String questionText,
        String keywordAnswer,
        @Valid List<OptionInput> options,
        int position,
        @Positive BigDecimal points,
        UUID learningOutcomeId,
        BloomLevel bloomLevel) {

    public AddQuestionRequest(QuestionType questionType, String questionText, String keywordAnswer,
                              List<OptionInput> options, int position, BigDecimal points) {
        this(questionType, questionText, keywordAnswer, options, position, points, null, null);
    }
}
