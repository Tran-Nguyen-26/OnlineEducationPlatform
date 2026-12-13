package com.oep.corelms.repository;

import com.oep.coremodel.entity.quiz.QuizAttempt;
import com.oep.coremodel.enums.QuizAttemptStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

/** Read-only mirror of assessment-service's own repository (shared table, same pattern as EnrollmentRepository). */
public interface QuizAttemptRepository extends JpaRepository<QuizAttempt, UUID> {
    boolean existsByQuiz_IdAndEnrollment_Id(UUID quizId, UUID enrollmentId);
    boolean existsByQuiz_IdAndEnrollment_IdAndStatus(UUID quizId, UUID enrollmentId, QuizAttemptStatus status);
    boolean existsByQuiz_IdAndEnrollment_IdAndStatusNot(UUID quizId, UUID enrollmentId, QuizAttemptStatus status);
    List<QuizAttempt> findByQuiz_IdAndEnrollment_IdOrderByAttemptNumberAsc(UUID quizId, UUID enrollmentId);
    boolean existsByEnrollment_IdAndQuiz_Course_IdAndStatus(UUID enrollmentId, UUID courseId, QuizAttemptStatus status);
    @Query("select a from QuizAttempt a join fetch a.quiz q join fetch q.course " +
           "where a.enrollment.student.id = :studentId " +
           "and a.status = com.oep.coremodel.enums.QuizAttemptStatus.IN_PROGRESS " +
           "and q.timeLimitSeconds is not null")
    List<QuizAttempt> findActiveTimedAttempts(@Param("studentId") UUID studentId);

    boolean existsByEnrollment_Student_IdAndStatusAndQuiz_QuizTypeNot(
            UUID studentId, QuizAttemptStatus status, com.oep.coremodel.enums.QuizType excludedType);
}
