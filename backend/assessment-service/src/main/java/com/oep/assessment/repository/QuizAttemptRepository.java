package com.oep.assessment.repository;

import com.oep.coremodel.entity.quiz.QuizAttempt;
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
}
