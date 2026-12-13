package com.oep.corelms.scheduler;

import com.oep.corelms.repository.QuizRepository;
import com.oep.corelms.service.ExamPrewarmService;
import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.enums.QuizType;
import com.oep.coremodel.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Automatically pre-warms upcoming MASS_EXAM quizzes into Redis at T-15 minutes before startTime
 * so 500+ CCU exam starts hit Redis rather than querying Postgres question pools.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ExamPrewarmScheduler {

    private static final Duration LOOKAHEAD = Duration.ofMinutes(20);
    private static final Duration LOOKBACK = Duration.ofMinutes(15);

    private final QuizRepository quizzes;
    private final ExamPrewarmService examPrewarmService;
    private final StringRedisTemplate redis;

    @Scheduled(cron = "${oep.exam.prewarm-cron:0 * * * * *}")
    @SchedulerLock(name = "examPrewarmSweep", lockAtMostFor = "PT2M", lockAtLeastFor = "PT10S")
    public void sweepUpcomingMassExams() {
        Instant now = Instant.now();
        List<Quiz> upcoming = quizzes.findByQuizTypeAndLockedFalseAndStartTimeBetween(
                QuizType.MASS_EXAM, now.minus(LOOKBACK), now.plus(LOOKAHEAD));
        if (upcoming.isEmpty()) {
            return;
        }
        for (Quiz quiz : upcoming) {
            if (quiz.getEndTime() != null && !quiz.getEndTime().isAfter(now)) {
                continue;
            }
            String key = ExamPrewarmService.PUBLIC_KEY_PREFIX + quiz.getId();
            try {
                if (Boolean.TRUE.equals(redis.hasKey(key))) {
                    continue;
                }
            } catch (Exception ex) {
                log.debug("Redis check skipped during prewarm sweep for {}: {}", quiz.getId(), ex.getMessage());
            }
            try {
                examPrewarmService.prewarm(quiz.getId());
                log.info("Auto pre-warmed MASS_EXAM quiz {}", quiz.getId());
            } catch (BusinessException ex) {
                log.debug("Skipping auto pre-warm for quiz {}: {}", quiz.getId(), ex.getMessage());
            } catch (Exception ex) {
                log.warn("Failed auto pre-warm for quiz {}: {}", quiz.getId(), ex.getMessage());
            }
        }
    }
}
