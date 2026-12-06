package com.oep.corelms.dto.admin;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record CourseAnalyticsResponse(
        UUID courseId,
        String courseTitle,
        List<LessonDropOffItem> lessonDropOff,
        LearningGainSummary learningGain,
        List<LoMasteryItem> loMasteryMap,
        CsatNpsSummary csatNps,
        AiFinOpsSummary aiFinOps) {

    public record LessonDropOffItem(
            UUID lessonId,
            String moduleTitle,
            String lessonTitle,
            long enrolledCount,
            long startedCount,
            long completedCount,
            double avgWatchedPercent,
            double completionRate,
            double dropOffRate) {}

    public record LearningGainBucket(String bucket, long count) {}

    public record LearningGainSummary(
            long pairedStudentCount,
            double avgPrePercent,
            double avgPostPercent,
            double avgLearningGain,
            double normalizedGain,
            List<LearningGainBucket> distribution) {}

    public record LoMasteryItem(
            UUID learningOutcomeId,
            String code,
            String title,
            String bloomLevel,
            long questionCount,
            long answerCount,
            double correctRate,
            String masteryLevel) {}

    public record SurveyCommentItem(
            UUID id,
            int csatScore,
            int npsScore,
            String comment,
            Instant submittedAt) {}

    public record CsatNpsSummary(
            long responseCount,
            double avgCsat,
            double npsScore,
            long promoters,
            long passives,
            long detractors,
            List<SurveyCommentItem> recentComments) {}

    public record DailyAiUsage(
            String date,
            long turns,
            long inputTokens,
            long outputTokens,
            double estimatedCostUsd) {}

    public record AiFinOpsSummary(
            long totalTurns,
            long answeredTurns,
            long abstainedTurns,
            long fallbackTurns,
            long inputTokens,
            long outputTokens,
            double estimatedCostUsd,
            double avgLatencyMs,
            double p95LatencyMs,
            long mistakeCacheEntries,
            long mistakeCacheHits,
            long estimatedSavedTokens,
            List<DailyAiUsage> daily) {}
}
