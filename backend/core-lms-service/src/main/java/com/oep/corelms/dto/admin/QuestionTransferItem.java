package com.oep.corelms.dto.admin;

import com.oep.coremodel.enums.BloomLevel;
import com.oep.coremodel.enums.QuestionType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/** One question in the import/export format (JSON as-is; CSV is mapped to/from this shape). */
public record QuestionTransferItem(
        @NotNull QuestionType questionType,
        @NotBlank String questionText,
        String keywordAnswer,
        List<OptionInput> options,
        BloomLevel bloomLevel,
        String learningOutcomeCode) {

    public QuestionTransferItem(QuestionType questionType, String questionText, String keywordAnswer,
                                List<OptionInput> options) {
        this(questionType, questionText, keywordAnswer, options, null, null);
    }
}
