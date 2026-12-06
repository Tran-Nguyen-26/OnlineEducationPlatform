package com.oep.assessment.repository;

import com.oep.coremodel.entity.quiz.QuizAttempt;
import com.oep.coremodel.enums.QuizAttemptStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface QuizAttemptRepository extends JpaRepository<QuizAttempt, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from QuizAttempt a where a.id = :id")
    Optional<QuizAttempt> findByIdForUpdate(@Param("id") UUID id);

    List<QuizAttempt> findByQuiz_IdAndEnrollment_IdOrderByAttemptNumberAsc(UUID quizId, UUID enrollmentId);
    long countByQuiz_IdAndEnrollment_Id(UUID quizId, UUID enrollmentId);
    Optional<QuizAttempt> findByIdAndEnrollment_Id(UUID id, UUID enrollmentId);
    List<QuizAttempt> findByQuiz_IdOrderByStartedAtDesc(UUID quizId);

    @Query("select a from QuizAttempt a join fetch a.quiz q join fetch q.course " +
           "where a.enrollment.student.id = :studentId and a.status = :status")
    List<QuizAttempt> findByEnrollment_Student_IdAndStatus(@Param("studentId") UUID studentId,
                                                           @Param("status") QuizAttemptStatus status);
}
