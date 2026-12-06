package com.oep.corelms.repository;

import com.oep.coremodel.entity.quiz.QuizQuestion;
import com.oep.coremodel.entity.quiz.QuizQuestionId;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface QuizQuestionRepository extends JpaRepository<QuizQuestion, QuizQuestionId> {
    List<QuizQuestion> findByQuiz_IdOrderByPositionAsc(UUID quizId);

    Optional<QuizQuestion> findByQuiz_IdAndQuestion_Id(UUID quizId, UUID questionId);

    long countByQuestion_Id(UUID questionId);

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"quiz", "question", "question.learningOutcome"})
    List<QuizQuestion> findByQuiz_Course_Id(UUID courseId);
}
