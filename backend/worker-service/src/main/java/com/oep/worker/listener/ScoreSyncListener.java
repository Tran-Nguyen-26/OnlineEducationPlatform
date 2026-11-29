package com.oep.worker.listener;

import com.oep.coremodel.constant.MessagingConstants;
import com.oep.coremodel.entity.quiz.QuizAttempt;
import com.oep.coremodel.entity.quiz.QuizResult;
import com.oep.coremodel.enums.QuizAttemptStatus;
import com.oep.coremodel.event.ExamScoreSyncEvent;
import com.oep.worker.repository.QuizAttemptRepository;
import com.oep.worker.repository.QuizResultRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;

/** Idempotently flushes an exam score sync event into quiz_attempts + quiz_results. */
@Slf4j
@Component
@RequiredArgsConstructor
public class ScoreSyncListener {

    private final QuizAttemptRepository attempts;
    private final QuizResultRepository quizResults;
    private final TransactionTemplate tx;

    @RabbitListener(queues = MessagingConstants.QUEUE_SCORE_SYNC)
    public void onScoreSync(ExamScoreSyncEvent event) {
        if (event == null || event.attemptId() == null) {
            return;
        }
        tx.executeWithoutResult(status -> {
            QuizAttempt attempt = attempts.findByIdForUpdate(event.attemptId()).orElse(null);
            if (attempt == null) {
                log.warn("ScoreSyncListener: attempt {} not found", event.attemptId());
                return;
            }
            if (attempt.getStatus() == QuizAttemptStatus.GRADED
                    || attempt.getStatus() == QuizAttemptStatus.AUTO_FINALIZED) {
                return;
            }
            QuizResult result = quizResults.findByAttempt_Id(attempt.getId()).orElseGet(() -> {
                QuizResult r = new QuizResult();
                r.setAttempt(attempt);
                return r;
            });
            BigDecimal score = event.score() != null ? event.score() : BigDecimal.ZERO;
            result.setAutoScore(score);
            result.setFinalScore(score);
            quizResults.save(result);

            attempt.setStatus(QuizAttemptStatus.GRADED);
            if (attempt.getSubmittedAt() == null && event.submittedAt() != null) {
                attempt.setSubmittedAt(event.submittedAt());
            }
            attempts.save(attempt);
        });
        log.info("Synced score for attempt {}", event.attemptId());
    }
}
