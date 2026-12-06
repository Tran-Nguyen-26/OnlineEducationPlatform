package com.oep.corelms.service;

import com.oep.corelms.repository.CourseRepository;
import com.oep.corelms.repository.QuizAttemptRepository;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.enums.CourseLifecycleStatus;
import com.oep.coremodel.enums.CoursePhase;
import com.oep.coremodel.enums.QuizAttemptStatus;
import com.oep.coremodel.enums.QuizType;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;
import java.util.List;

/** Authoritative student/course/quiz guard for every public M7 request. */
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "oep.ai-tutor", name = "enabled", havingValue = "true")
public class AiTutorAccessPolicy {

    private final CourseRepository courses;
    private final EnrollmentAccessService enrollmentAccess;
    private final QuizAttemptRepository quizAttempts;
    private final LessonAccessService lessonAccess;
    private final ExamLockCheckService examLockCheck;

    @PersistenceContext
    private EntityManager em;

    public record AuthorizedLessonScope(UUID userId, UUID courseId, List<UUID> lessonIds) {
    }

    /** Resolve the student-readable lesson set in the same primary-routed authorization transaction. */
    @Transactional
    public AuthorizedLessonScope requireAuthorizedLessonScope(UUID userId, String role, UUID courseId) {
        Enrollment enrollment = requireCourseAccess(userId, role, courseId);
        return new AuthorizedLessonScope(userId, courseId,
                List.copyOf(lessonAccess.readableLessonIds(enrollment)));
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
        if (examLockCheck != null) {
            var activeExam = examLockCheck.inspectActiveExamFailClosed(userId);
            if (activeExam.isPresent() && !"MINI_QUIZ".equals(activeExam.get().quizType())) {
                throw new BusinessException(ErrorCode.QUIZ_LOCKED, "AI Tutor bị khóa trên toàn hệ thống khi bạn đang làm bài kiểm tra");
            }
        }
        if (quizAttempts.existsByEnrollment_Student_IdAndStatusAndQuiz_QuizTypeNot(
                userId, QuizAttemptStatus.IN_PROGRESS, QuizType.MINI_QUIZ)) {
            throw new BusinessException(ErrorCode.QUIZ_LOCKED, "AI Tutor is unavailable during an active quiz");
        }
        if (quizAttempts.existsByEnrollment_IdAndQuiz_Course_IdAndStatus(
                enrollment.getId(), courseId, QuizAttemptStatus.IN_PROGRESS)) {
            boolean blocking = em == null || hasBlockingOfficialOrTimedAttempt(enrollment.getId(), courseId);
            if (blocking) {
                throw new BusinessException(ErrorCode.QUIZ_LOCKED, "AI Tutor is unavailable during a course quiz");
            }
        }
        return enrollment;
    }

    private boolean hasBlockingOfficialOrTimedAttempt(UUID enrollmentId, UUID courseId) {
        Long count = em.createQuery(
                        "select count(a) from QuizAttempt a where a.enrollment.id = :eid "
                                + "and a.quiz.course.id = :cid and a.status = :st "
                                + "and a.quiz.quizType <> :mini", Long.class)
                .setParameter("eid", enrollmentId)
                .setParameter("cid", courseId)
                .setParameter("st", QuizAttemptStatus.IN_PROGRESS)
                .setParameter("mini", QuizType.MINI_QUIZ)
                .getSingleResult();
        return count != null && count > 0;
    }
}
