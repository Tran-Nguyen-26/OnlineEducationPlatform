package com.oep.assessment.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record PendingGradingResponse(
        UUID submissionId,
        UUID assignmentId,
        String assignmentTitle,
        UUID courseId,
        String courseTitle,
        String studentName,
        String studentEmail,
        String status,
        boolean late,
        Instant submittedAt,
        boolean anonymous,
        UUID claimedBy,
        String claimedByName,
        Instant claimedAt,
        Instant claimExpiresAt,
        List<GradeRubricScoreItem> rubricScores) {
}
