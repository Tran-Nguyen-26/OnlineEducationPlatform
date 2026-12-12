package com.oep.corelms.service;

import com.oep.corelms.repository.CourseRepository;
import com.oep.corelms.repository.QuizAttemptRepository;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.enums.CourseLifecycleStatus;
import com.oep.coremodel.enums.CoursePhase;
import com.oep.coremodel.enums.QuizAttemptStatus;
import com.oep.coremodel.enums.QuizType;
import com.oep.coremodel.exam.ActiveExamLock;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;
import java.util.List;

/** Authoritative student/course/quiz guard for every public M7 request. */
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "oep.ai-tutor", name = "enabled", havingValue = "true")
public class AiTutorAccessPolicy {

    private static final DefaultRedisScript<Long> DELETE_IF_SAME = new DefaultRedisScript<>(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) end return 0",
            Long.class);

    private final CourseRepository courses;
    private final EnrollmentAccessService enrollmentAccess;
    private final QuizAttemptRepository quizAttempts;
    private final LessonAccessService lessonAccess;
    private final ExamLockCheckService examLockCheck;
    private final StringRedisTemplate redis;

    @PersistenceContext
    private EntityManager em;

    public record AuthorizedLessonScope(UUID userId, UUID courseId, List<UUID> lessonIds) {
    }

    public record AuthorizedMistakeScope(List<UUID> lessonIds, boolean cacheOnly) {
    }

    /** Resolve the student-readable lesson set in the same primary-routed authorization transaction. */
    @Transactional
    public AuthorizedLessonScope requireAuthorizedLessonScope(UUID userId, String role, UUID courseId) {
        Enrollment enrollment = requireCourseAccess(userId, role, courseId);
        return new AuthorizedLessonScope(userId, courseId,
                List.copyOf(lessonAccess.readableLessonIds(enrollment)));
    }

    /** Finished courses and completed enrollments may read existing mistake guidance only. */
    @Transactional
    public AuthorizedMistakeScope requireMistakeReviewScope(UUID userId, String role, UUID courseId) {
        if (!"STUDENT".equals(role)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "AI Tutor is available to students only");
        }
        Course course = courses.findById(courseId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Course not found"));
        if (course.getLifecycleStatus() != CourseLifecycleStatus.PUBLISHED
                && course.getLifecycleStatus() != CourseLifecycleStatus.ARCHIVED) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "Course is not available");
        }
        Enrollment enrollment = enrollmentAccess.requireReadableEnrollment(courseId, userId);
        if (course.currentPhase() == CoursePhase.UPCOMING) {
            throw new BusinessException(ErrorCode.COURSE_NOT_OPEN, "Course learning content is not open yet");
        }
        requireNoActiveExam(userId);
        boolean cacheOnly = course.getLifecycleStatus() == CourseLifecycleStatus.ARCHIVED
                || course.currentPhase() == CoursePhase.ENDED
                || enrollment.getStatus() == com.oep.coremodel.enums.EnrollmentStatus.COMPLETED;
        return new AuthorizedMistakeScope(
                List.copyOf(lessonAccess.readableLessonIds(enrollment)), cacheOnly);
    }

    /**
     * Uses a primary-routed transaction: a replica can lag a newly started quiz or revoked enrollment.
     * A live exam attempt in any course blocks AI; MINI_QUIZ remains available for guided practice.
     * Lesson-level visibility is a separate check before retrieval; a passed course check does not
     * authorize evidence from sequential lessons that have not opened for this student.
     */
    @Transactional
    public Enrollment requireCourseAccess(UUID userId, String role, UUID courseId) {
        if (!"STUDENT".equals(role)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "AI Tutor is available to students only");
        }
        Course course = courses.findById(courseId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Course not found"));
        if (course.getLifecycleStatus() != CourseLifecycleStatus.PUBLISHED) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "Course is not published");
        }
        Enrollment enrollment = enrollmentAccess.requireActiveEnrollment(courseId, userId);
        if (course.currentPhase() == CoursePhase.UPCOMING) {
            throw new BusinessException(ErrorCode.COURSE_NOT_OPEN, "Course learning content is not open yet");
        }
        if (course.currentPhase() == CoursePhase.ENDED) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "AI Tutor is unavailable after course has ended");
        }
        requireNoActiveExam(userId);
        return enrollment;
    }

    private void requireNoActiveExam(UUID userId) {

        String cachedExam = null;
        if (redis != null) {
            try {
                cachedExam = redis.opsForValue().get(ActiveExamLock.key(userId));
            } catch (RuntimeException ignored) {
                // Redis is advisory. The primary DB check below is mandatory and fails closed.
            }
        }
        boolean activeExam;
        try {
            activeExam = quizAttempts.existsByEnrollment_Student_IdAndStatusAndQuiz_QuizTypeNot(
                    userId, QuizAttemptStatus.IN_PROGRESS, QuizType.MINI_QUIZ);
        } catch (RuntimeException ex) {
            throw new BusinessException(ErrorCode.AI_TUTOR_UNAVAILABLE,
                    "AI Tutor cannot verify active exam state");
        }
        if (activeExam && em != null) {
            activeExam = hasUnexpiredBlockingAttempt(userId);
        }
        boolean activeCachedExam = examLockCheck.inspectActiveExamFailClosed(userId).isPresent();
        if (cachedExam != null && !activeCachedExam && !activeExam && redis != null) {
            try {
                redis.execute(DELETE_IF_SAME, List.of(ActiveExamLock.key(userId)), cachedExam);
            } catch (RuntimeException ignored) {
                // A stale key is harmless: the DB remains authoritative on every request.
            }
        }
        if (activeExam || activeCachedExam) {
            throw new BusinessException(ErrorCode.QUIZ_LOCKED, "AI Tutor is unavailable during an active quiz");
        }

    }

    private boolean hasUnexpiredBlockingAttempt(UUID userId) {
        var q = em.createQuery(
                "select a from QuizAttempt a join fetch a.quiz q "
                        + "where a.enrollment.student.id = :uid and a.status = :st "
                        + "and q.quizType <> :mini",
                com.oep.coremodel.entity.quiz.QuizAttempt.class);
        if (q == null) {
            return true;
        }
        List<com.oep.coremodel.entity.quiz.QuizAttempt> list = q
                .setParameter("uid", userId)
                .setParameter("st", QuizAttemptStatus.IN_PROGRESS)
                .setParameter("mini", QuizType.MINI_QUIZ)
                .getResultList();
        java.time.Instant now = java.time.Instant.now();
        for (var attempt : list) {
            if (!isAttemptExpired(attempt, now)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isAttemptExpired(com.oep.coremodel.entity.quiz.QuizAttempt attempt, java.time.Instant now) {
        var quiz = attempt.getQuiz();
        if (quiz.getQuizType() == QuizType.MASS_EXAM) {
            java.time.Instant end = quiz.getEndTime();
            if (quiz.getTimeLimitSeconds() != null && attempt.getStartedAt() != null) {
                java.time.Instant byLimit = attempt.getStartedAt().plusSeconds(quiz.getTimeLimitSeconds());
                end = (end == null || byLimit.isBefore(end)) ? byLimit : end;
            }
            return end != null && now.isAfter(end.plusSeconds(30L));
        }
        boolean pastLimit = quiz.getTimeLimitSeconds() != null && attempt.getStartedAt() != null
                && now.isAfter(attempt.getStartedAt().plusSeconds(quiz.getTimeLimitSeconds() + 30L));
        boolean pastDeadline = quiz.getDeadline() != null && now.isAfter(quiz.getDeadline().plusSeconds(30L));
        return pastLimit || pastDeadline;
    }

    private boolean hasBlockingOfficialOrTimedAttempt(UUID enrollmentId, UUID courseId) {
        var q = em.createQuery(
                "select a from QuizAttempt a join fetch a.quiz q where a.enrollment.id = :eid "
                        + "and q.course.id = :cid and a.status = :st "
                        + "and q.quizType <> :mini", com.oep.coremodel.entity.quiz.QuizAttempt.class);
        if (q == null) {
            return true;
        }
        java.time.Instant now = java.time.Instant.now();
        return q.setParameter("eid", enrollmentId)
                .setParameter("cid", courseId)
                .setParameter("st", QuizAttemptStatus.IN_PROGRESS)
                .setParameter("mini", QuizType.MINI_QUIZ)
                .getResultList()
                .stream()
                .anyMatch(a -> !isAttemptExpired(a, now));
    }
}
