package com.oep.worker.scheduler;

import com.oep.coremodel.entity.quiz.QuizAttempt;
import com.oep.coremodel.event.ExamSubmissionQueuedEvent;
import com.oep.worker.listener.ExamSubmissionListener;
import com.oep.worker.repository.QuizAttemptRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

/**
 * Periodically sweeps MASS_EXAM attempts still IN_PROGRESS past {@code quiz.endTime + 30s} grace,
 * auto-finalizing & grading them idempotently from Redis drafts and clearing {@code active_exam:{userId}}.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MassExamAutoFinalizeScheduler {

    private static final long LATE_GRACE_SECONDS = 30L;

    private final QuizAttemptRepository attempts;
    private final ExamSubmissionListener submissionListener;

    @Scheduled(fixedDelay = 15000, initialDelay = 15000)
    @SchedulerLock(name = "massExamAutoFinalize", lockAtMostFor = "PT2M", lockAtLeastFor = "PT5S")
    public void sweep() {
        Instant now = Instant.now();
        Instant cutoff = now.minusSeconds(LATE_GRACE_SECONDS);
        List<QuizAttempt> expired = attempts.findExpiredMassExamInProgress(cutoff);
        if (expired.isEmpty()) {
            return;
        }
        log.info("MassExamAutoFinalizeScheduler: finalizing {} expired MASS_EXAM attempt(s)", expired.size());
        for (QuizAttempt attempt : expired) {
            try {
                Instant submittedAt = attempt.getQuiz().getEndTime() != null
                        ? attempt.getQuiz().getEndTime()
                        : now;
                ExamSubmissionQueuedEvent event = new ExamSubmissionQueuedEvent(
                        attempt.getId(),
                        attempt.getQuiz().getId(),
                        attempt.getEnrollment().getId(),
                        submittedAt,
                        attempt.getInteractionTimestamp(),
                        true);
                submissionListener.processSubmission(event);
                submissionListener.clearActiveExamLockIfOwned(
                        attempt.getEnrollment().getStudent().getId(), attempt.getId());
            } catch (Exception ex) {
                log.error("Failed to auto-finalize MASS_EXAM attempt {}: {}", attempt.getId(), ex.getMessage(), ex);
            }
        }
    }
}
