package com.oep.assessment.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record DraftAnswerPayload(
        UUID questionId,
        UUID selectedOptionId,
        List<UUID> selectedOptionIds,
        String textAnswer,
        String keywordAnswer,
        Instant interactionTimestamp,
        long clientSeq) {

    public List<UUID> effectiveOptionIds() {
        if (selectedOptionIds != null && !selectedOptionIds.isEmpty()) {
            return selectedOptionIds;
        }
        return selectedOptionId == null ? List.of() : List.of(selectedOptionId);
    }

    public String effectiveTextAnswer() {
        return textAnswer != null ? textAnswer : keywordAnswer;
    }
}
