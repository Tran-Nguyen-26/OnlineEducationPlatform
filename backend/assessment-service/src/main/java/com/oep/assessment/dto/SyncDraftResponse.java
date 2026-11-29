package com.oep.assessment.dto;

import java.time.Instant;
import java.util.UUID;

public record SyncDraftResponse(
        UUID attemptId,
        int syncedCount,
        Instant syncedAt) {
}
