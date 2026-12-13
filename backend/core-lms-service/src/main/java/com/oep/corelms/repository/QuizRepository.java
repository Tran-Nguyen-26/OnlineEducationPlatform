package com.oep.corelms.repository;

import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.enums.QuizType;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface QuizRepository extends JpaRepository<Quiz, UUID> {
    List<Quiz> findByCourse_IdOrderByCreatedAtDesc(UUID courseId);
    List<Quiz> findByLesson_Id(UUID lessonId);
    List<Quiz> findByQuizTypeAndLockedFalseAndStartTimeBetween(QuizType quizType, Instant from, Instant to);
}
