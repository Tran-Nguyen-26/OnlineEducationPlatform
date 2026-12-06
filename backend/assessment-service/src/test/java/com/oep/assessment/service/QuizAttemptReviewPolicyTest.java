package com.oep.assessment.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.oep.assessment.repository.*;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.quiz.*;
import com.oep.coremodel.enums.QuestionType;
import com.oep.coremodel.enums.QuizType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class QuizAttemptReviewPolicyTest {
    @Test
    void essayFeedbackFollowsExamAnswerReleasePolicy() {
        UUID attemptId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        Quiz quiz = new Quiz();
        quiz.setId(UUID.randomUUID());
        quiz.setQuizType(QuizType.MASS_EXAM);
        quiz.setShowCorrectAnswers(true);
        quiz.setShowScore(true);
        quiz.setDeadline(Instant.now().plusSeconds(3600));

        User student = new User();
        student.setId(studentId);
        Enrollment enrollment = new Enrollment();
        enrollment.setStudent(student);
        QuizAttempt attempt = new QuizAttempt();
        attempt.setQuiz(quiz);
        attempt.setEnrollment(enrollment);
        attempt.setAttemptNumber(1);

        Question question = new Question();
        question.setId(UUID.randomUUID());
        question.setQuestionType(QuestionType.ESSAY);
        question.setQuestionText("Explain the method");
        QuizQuestion quizQuestion = new QuizQuestion();
        quizQuestion.setQuestion(question);
        quizQuestion.setPoints(BigDecimal.TEN);
        QuizAnswer answer = new QuizAnswer();
        answer.setQuestion(question);
        answer.setTextAnswer("Student response");
        answer.setAwardedScore(BigDecimal.valueOf(8));
        answer.setFeedback("The correct method is ...");
        QuizResult result = new QuizResult();
        result.setFinalScore(BigDecimal.valueOf(8));

        QuizAttemptRepository attempts = mock(QuizAttemptRepository.class);
        QuizQuestionRepository quizQuestions = mock(QuizQuestionRepository.class);
        QuizAnswerRepository quizAnswers = mock(QuizAnswerRepository.class);
        QuizResultRepository quizResults = mock(QuizResultRepository.class);
        when(attempts.findById(attemptId)).thenReturn(Optional.of(attempt));
        when(quizQuestions.findByQuiz_IdOrderByPositionAsc(quiz.getId())).thenReturn(List.of(quizQuestion));
        when(quizAnswers.findByAttempt_Id(attemptId)).thenReturn(List.of(answer));
        when(quizResults.findByAttempt_Id(attemptId)).thenReturn(Optional.of(result));
        QuizAttemptService service = new QuizAttemptService(mock(AuditTrail.class), mock(QuizRepository.class),
                quizQuestions, mock(QuestionOptionRepository.class), attempts, quizAnswers, quizResults,
                mock(EnrollmentRepository.class), mock(LessonRepository.class), mock(LessonContentRepository.class),
                mock(LessonProgressRepository.class), mock(VideoHeartbeatLogRepository.class),
                mock(ActiveExamLockService.class), mock(ActiveExamLockPublisher.class),
                mock(org.springframework.data.redis.core.StringRedisTemplate.class), new ObjectMapper(),
                mock(org.springframework.transaction.PlatformTransactionManager.class));

        var beforeClose = service.review(attemptId, studentId).essays().getFirst();
        assertNull(beforeClose.feedback());
        assertEquals(BigDecimal.valueOf(8), beforeClose.awardedScore());
        assertTrue(beforeClose.graded());

        quiz.setDeadline(Instant.now().minusSeconds(1));
        assertEquals("The correct method is ...", service.review(attemptId, studentId).essays().getFirst().feedback());

        quiz.setQuizType(QuizType.POST_TEST);
        quiz.setMaxAttempts(2);
        result.setFinalScore(BigDecimal.valueOf(6));
        assertNull(service.review(attemptId, studentId).essays().getFirst().feedback());
        attempt.setAttemptNumber(2);
        assertNotNull(service.review(attemptId, studentId).essays().getFirst().feedback());
    }
}
