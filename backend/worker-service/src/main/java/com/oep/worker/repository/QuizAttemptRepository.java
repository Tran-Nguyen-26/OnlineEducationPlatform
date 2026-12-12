package com.oep.worker.repository;

import com.oep.coremodel.entity.quiz.QuizAttempt;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface QuizAttemptRepository extends JpaRepository<QuizAttempt, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from QuizAttempt a join fetch a.quiz q join fetch a.enrollment e join fetch e.student where a.id = :id")
    Optional<QuizAttempt> findByIdForUpdate(@Param("id") UUID id);

    @Query("select a from QuizAttempt a join fetch a.quiz q join fetch a.enrollment e join fetch e.student "
            + "where q.quizType = com.oep.coremodel.enums.QuizType.MASS_EXAM "
            + "and a.status = com.oep.coremodel.enums.QuizAttemptStatus.IN_PROGRESS "
            + "and q.endTime is not null and q.endTime < :cutoff")
    List<QuizAttempt> findExpiredMassExamInProgress(@Param("cutoff") Instant cutoff);

    @Query("select a from QuizAttempt a join fetch a.quiz q join fetch a.enrollment e join fetch e.student "
            + "where q.quizType <> com.oep.coremodel.enums.QuizType.MASS_EXAM "
            + "and a.status = com.oep.coremodel.enums.QuizAttemptStatus.IN_PROGRESS "
            + "and (q.timeLimitSeconds is not null or q.deadline is not null)")
    List<QuizAttempt> findActiveTimedNonMassAttempts();
}
