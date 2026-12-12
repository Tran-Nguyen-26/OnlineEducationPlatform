package com.oep.worker.scheduler;

import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.entity.quiz.QuizAttempt;
import com.oep.coremodel.entity.quiz.QuizResult;
import com.oep.coremodel.enums.QuizAttemptStatus;
import com.oep.worker.listener.ExamSubmissionListener;
import com.oep.worker.repository.QuizAttemptRepository;
import com.oep.worker.repository.QuizResultRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Periodically closes stale IN_PROGRESS attempts (PRE_TEST/POST_TEST/MINI_QUIZ) whose time limit
 * (+30s grace) or deadline has passed, preventing permanent cross-course AI Tutor QUIZ_LOCKED states.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TimedAttemptTimeoutScheduler {

    private static final long LATE_GRACE_SECONDS = 30L;

    private final QuizAttemptRepository attempts;
    private final QuizResultRepository results;
    private final ExamSubmissionListener submissionListener;
    private final TransactionTemplate tx;

    @Scheduled(fixedDelay = 60000, initialDelay = 30000)
    @SchedulerLock(name = "timedAttemptTimeoutSweep", lockAtMostFor = "PT2M", lockAtLeastFor = "PT10S")
    public void sweep() {
        Instant now = Instant.now();
        List<QuizAttempt> candidates = attempts.findActiveTimedNonMassAttempts();
        for (QuizAttempt candidate : candidates) {
            if (!isExpired(candidate, candidate.getQuiz(), now)) {
                continue;
            }
            try {
                tx.executeWithoutResult(status -> {
                    QuizAttempt attempt = attempts.findByIdForUpdate(candidate.getId()).orElse(null);
                    if (attempt == null || attempt.getStatus() != QuizAttemptStatus.IN_PROGRESS) {
                        return;
                    }
                    if (!isExpired(attempt, attempt.getQuiz(), now)) {
                        return;
                    }
                    attempt.setStatus(QuizAttemptStatus.TIMED_OUT);
                    attempt.setSubmittedAt(now);
                    attempts.save(attempt);
                    results.findByAttempt_Id(attempt.getId()).orElseGet(() -> {
                        QuizResult r = new QuizResult();
                        r.setAttempt(attempt);
                        r.setAutoScore(BigDecimal.ZERO);
                        r.setFinalScore(BigDecimal.ZERO);
                        return results.save(r);
                    });
                });
                submissionListener.clearActiveExamLockIfOwned(
                        candidate.getEnrollment().getStudent().getId(), candidate.getId());
            } catch (Exception ex) {
                log.warn("Failed to close expired quiz attempt {}: {}", candidate.getId(), ex.getMessage());
            }
        }
    }

    private static boolean isExpired(QuizAttempt attempt, Quiz quiz, Instant now) {
        if (quiz == null) return false;
        boolean pastTimeLimit = quiz.getTimeLimitSeconds() != null && attempt.getStartedAt() != null
                && now.isAfter(attempt.getStartedAt().plusSeconds(quiz.getTimeLimitSeconds() + LATE_GRACE_SECONDS));
        boolean pastDeadline = quiz.getDeadline() != null
                && now.isAfter(quiz.getDeadline().plusSeconds(LATE_GRACE_SECONDS));
        return pastTimeLimit || pastDeadline;
    }
}
