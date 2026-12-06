package com.oep.assessment.dto;

import jakarta.validation.Valid;

import java.time.Instant;
import java.util.List;

public record SyncDraftRequest(
        Instant interactionTimestamp,
        @Valid List<DraftAnswerPayload> answers) {
}
