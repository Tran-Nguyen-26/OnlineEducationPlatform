package com.oep.coremodel.event;

import java.time.Instant;
import java.util.UUID;

/** Assessment service -> Worker: persist and grade a queued exam submission asynchronously. */
public record ExamSubmissionQueuedEvent(
        UUID attemptId,
        UUID quizId,
        UUID enrollmentId,
        Instant submittedAt,
        Instant interactionTimestamp,
        boolean autoFinalized) {}
