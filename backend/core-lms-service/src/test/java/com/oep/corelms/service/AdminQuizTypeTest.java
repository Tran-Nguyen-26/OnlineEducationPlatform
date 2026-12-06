package com.oep.corelms.service;

import com.oep.corelms.dto.admin.UpdateQuizRequest;
import com.oep.corelms.repository.CourseModuleRepository;
import com.oep.corelms.repository.CourseRepository;
import com.oep.corelms.repository.LessonRepository;
import com.oep.corelms.repository.QuizQuestionRepository;
import com.oep.corelms.repository.QuizRepository;
import com.oep.corelms.repository.UserRepository;
import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.enums.QuizType;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AdminQuizTypeTest {
    @Test
    void cannotReclassifyAnExistingExamAsMiniQuiz() {
        QuizRepository quizzes = mock(QuizRepository.class);
        AdminQuizService service = new AdminQuizService(
                mock(CourseRepository.class), mock(CourseModuleRepository.class),
                mock(LessonRepository.class), quizzes,
                mock(QuizQuestionRepository.class), mock(UserRepository.class));
        UUID id = UUID.randomUUID();
        Quiz quiz = new Quiz();
        quiz.setQuizType(QuizType.PRE_TEST);
        when(quizzes.findById(id)).thenReturn(Optional.of(quiz));

        UpdateQuizRequest request = new UpdateQuizRequest(
                "Exam", null, null, null, null, null, null,
                null, null, null, null, null, null, QuizType.MINI_QUIZ, null);
        BusinessException error = assertThrows(BusinessException.class,
                () -> service.update(id, request));
        assertEquals(ErrorCode.INVALID_STATE_TRANSITION, error.getCode());
    }
}
