package com.oep.assessment.dto;

import java.time.Instant;
import java.util.UUID;

/** Lease details returned after claiming a submission or extending the lock heartbeat. */
public record ClaimSubmissionResponse(
        UUID submissionId,
        UUID claimedBy,
        Instant claimedAt,
        Instant claimExpiresAt,
        UUID lockToken,
        long version) {
}
