package com.oep.corelms.service;

import com.oep.corelms.repository.CourseModuleRepository;
import com.oep.corelms.repository.LessonContentRepository;
import com.oep.corelms.repository.LessonRepository;
import com.oep.corelms.repository.QuizAnswerRepository;
import com.oep.corelms.repository.QuizAttemptRepository;
import com.oep.corelms.repository.QuizQuestionRepository;
import com.oep.corelms.repository.QuizRepository;
import com.oep.corelms.repository.QuizResultRepository;
import com.oep.coremodel.entity.course.Lesson;
import com.oep.coremodel.entity.course.LessonContent;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.entity.quiz.QuizAnswer;
import com.oep.coremodel.entity.quiz.QuizAttempt;
import com.oep.coremodel.entity.quiz.QuizQuestion;
import com.oep.coremodel.entity.quiz.QuizResult;
import com.oep.coremodel.enums.QuizAttemptStatus;
import com.oep.coremodel.enums.QuizType;
import com.oep.coremodel.enums.UploadStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Evaluates PRE_TEST results (read-only on QuizAttemptRepository & QuizResultRepository, INV-03 compliant) to
 * determine fast-track exemptions (>= 85.00% overall when questions lack LearningOutcomes, or >= 85.00% per LO).
 * Fast-track bypasses sequential lesson lock and minVideoPercentage, but never replaces POST_TEST or MASS_EXAM.
 */
@Service
@RequiredArgsConstructor
public class FastTrackEvaluationService {

    private static final BigDecimal PASS_THRESHOLD = new BigDecimal("85.00");

    private final QuizRepository quizzes;
    private final QuizAttemptRepository quizAttempts;
    private final QuizResultRepository quizResults;
    private final QuizQuestionRepository quizQuestions;
    private final QuizAnswerRepository quizAnswers;
    private final CourseModuleRepository modules;
    private final LessonRepository lessons;
    private final LessonContentRepository lessonContents;

    public record Evaluation(Map<UUID, UUID> exemptLessonToSourceQuiz) {
        public static final Evaluation EMPTY = new Evaluation(Map.of());

        public Set<UUID> exemptLessonIds() {
            return exemptLessonToSourceQuiz.keySet();
        }

        public boolean isExempt(UUID lessonId) {
            return exemptLessonToSourceQuiz.containsKey(lessonId);
        }

        public UUID sourceQuizFor(UUID lessonId) {
            return exemptLessonToSourceQuiz.get(lessonId);
        }
    }

    @Transactional(readOnly = true)
    public Evaluation evaluate(Enrollment enrollment) {
        if (enrollment == null || enrollment.getId() == null || enrollment.getCourse() == null) {
            return Evaluation.EMPTY;
        }
        UUID courseId = enrollment.getCourse().getId();
        List<Quiz> preTests = quizzes.findByCourse_IdOrderByCreatedAtDesc(courseId).stream()
                .filter(q -> !q.isLocked() && q.getQuizType() == QuizType.PRE_TEST)
                .toList();
        if (preTests.isEmpty()) {
            return Evaluation.EMPTY;
        }

        Map<UUID, UUID> exemptLessonToQuiz = new HashMap<>();
        List<Lesson> courseLessons = null;
        Map<UUID, UUID> lessonToModuleId = null;

        for (Quiz preTest : preTests) {
            List<QuizAttempt> completedAttempts = quizAttempts
                    .findByQuiz_IdAndEnrollment_IdOrderByAttemptNumberAsc(preTest.getId(), enrollment.getId())
                    .stream()
                    .filter(a -> a.getStatus() != QuizAttemptStatus.IN_PROGRESS)
                    .toList();
            if (completedAttempts.isEmpty()) {
                continue;
            }

            QuizAttempt bestAttempt = null;
            BigDecimal bestScore = null;
            for (QuizAttempt attempt : completedAttempts) {
                BigDecimal score = quizResults.findByAttempt_Id(attempt.getId())
                        .map(QuizResult::getFinalScore)
                        .orElse(null);
                if (score == null) {
                    continue;
                }
                if (bestScore == null || score.compareTo(bestScore) > 0) {
                    bestScore = score;
                    bestAttempt = attempt;
                }
            }
            if (bestAttempt == null || bestScore == null) {
                continue;
            }

            List<QuizQuestion> pool = quizQuestions.findByQuiz_IdOrderByPositionAsc(preTest.getId());
            if (pool.isEmpty()) {
                continue;
            }

            boolean hasLearningOutcomes = pool.stream()
                    .anyMatch(qq -> qq.getQuestion().getLearningOutcome() != null);

            if (courseLessons == null) {
                Map<UUID, UUID> moduleByLesson = new HashMap<>();
                List<Lesson> collected = new java.util.ArrayList<>();
                for (var m : modules.findByCourse_IdOrderByPositionAsc(courseId)) {
                    for (Lesson lesson : lessons.findByModule_IdOrderByPositionAsc(m.getId())) {
                        moduleByLesson.put(lesson.getId(), m.getId());
                        collected.add(lesson);
                    }
                }
                collected.sort(Comparator.comparingInt(Lesson::getPosition));
                courseLessons = collected;
                lessonToModuleId = moduleByLesson;
            }

            if (hasLearningOutcomes) {
                Set<UUID> exemptLoIds = evaluatePerLearningOutcome(pool, bestAttempt);
                if (!exemptLoIds.isEmpty()) {
                    for (Lesson lesson : courseLessons) {
                        if (lessonMatchesAnyLo(lesson, exemptLoIds)) {
                            exemptLessonToQuiz.putIfAbsent(lesson.getId(), preTest.getId());
                        }
                    }
                }
            } else {
                BigDecimal totalMax = pool.stream()
                        .map(QuizQuestion::getPoints)
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
                if (isAtLeast85Percent(bestScore, totalMax)) {
                    UUID scopedModuleId = preTest.getModule() != null
                            ? preTest.getModule().getId()
                            : (preTest.getLesson() != null && preTest.getLesson().getModule() != null
                                    ? preTest.getLesson().getModule().getId()
                                    : null);
                    for (Lesson lesson : courseLessons) {
                        UUID lessonModuleId = lessonToModuleId.get(lesson.getId());
                        if (scopedModuleId == null || scopedModuleId.equals(lessonModuleId)) {
                            exemptLessonToQuiz.putIfAbsent(lesson.getId(), preTest.getId());
                        }
                    }
                }
            }
        }

        return exemptLessonToQuiz.isEmpty() ? Evaluation.EMPTY : new Evaluation(Map.copyOf(exemptLessonToQuiz));
    }

    private Set<UUID> evaluatePerLearningOutcome(List<QuizQuestion> pool, QuizAttempt attempt) {
        Map<UUID, BigDecimal> maxByLo = new HashMap<>();
        Map<UUID, UUID> questionToLo = new HashMap<>();
        for (QuizQuestion qq : pool) {
            if (qq.getQuestion().getLearningOutcome() == null) {
                continue;
            }
            UUID loId = qq.getQuestion().getLearningOutcome().getId();
            questionToLo.put(qq.getQuestion().getId(), loId);
            maxByLo.merge(loId, qq.getPoints(), BigDecimal::add);
        }
        Map<UUID, BigDecimal> earnedByLo = new HashMap<>();
        List<QuizAnswer> answers = quizAnswers.findByAttempt_Id(attempt.getId());
        for (QuizAnswer ans : answers) {
            UUID loId = questionToLo.get(ans.getQuestion().getId());
            if (loId != null && ans.getAwardedScore() != null) {
                earnedByLo.merge(loId, ans.getAwardedScore(), BigDecimal::add);
            }
        }
        Set<UUID> exemptLos = new HashSet<>();
        for (Map.Entry<UUID, BigDecimal> entry : maxByLo.entrySet()) {
            UUID loId = entry.getKey();
            BigDecimal max = entry.getValue();
            BigDecimal earned = earnedByLo.getOrDefault(loId, BigDecimal.ZERO);
            if (isAtLeast85Percent(earned, max)) {
                exemptLos.add(loId);
            }
        }
        return exemptLos;
    }

    private boolean lessonMatchesAnyLo(Lesson lesson, Set<UUID> exemptLoIds) {
        if (lesson.getLearningOutcome() != null) {
            return exemptLoIds.contains(lesson.getLearningOutcome().getId());
        }
        List<UUID> contentLoIds = lessonContents.findByLesson_IdOrderByPositionAsc(lesson.getId()).stream()
                .filter(c -> c.getUploadStatus() == UploadStatus.AVAILABLE && c.getLearningOutcome() != null)
                .map(c -> c.getLearningOutcome().getId())
                .collect(Collectors.toList());
        return !contentLoIds.isEmpty() && contentLoIds.stream().allMatch(exemptLoIds::contains);
    }

    private static boolean isAtLeast85Percent(BigDecimal earned, BigDecimal max) {
        if (earned == null || max == null || max.signum() <= 0) {
            return false;
        }
        BigDecimal pct = earned.multiply(BigDecimal.valueOf(100))
                .divide(max, 4, RoundingMode.HALF_UP);
        return pct.compareTo(PASS_THRESHOLD) >= 0;
    }
}
