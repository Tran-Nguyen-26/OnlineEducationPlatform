package com.oep.corelms.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.oep.corelms.repository.QuestionOptionRepository;
import com.oep.corelms.repository.QuizAnswerRepository;
import com.oep.corelms.repository.QuizAttemptRepository;
import com.oep.corelms.repository.QuizQuestionRepository;
import com.oep.corelms.repository.QuizResultRepository;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.quiz.Question;
import com.oep.coremodel.entity.quiz.QuestionOption;
import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.entity.quiz.QuizAnswer;
import com.oep.coremodel.entity.quiz.QuizAttempt;
import com.oep.coremodel.entity.quiz.QuizQuestion;
import com.oep.coremodel.entity.quiz.QuizResult;
import com.oep.coremodel.enums.QuestionType;
import com.oep.coremodel.enums.QuizAttemptStatus;
import com.oep.coremodel.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiTutorMistakeReviewServiceTest {
    private final QuizAttemptRepository attempts = mock(QuizAttemptRepository.class);
    private final QuizAnswerRepository answers = mock(QuizAnswerRepository.class);
    private final QuizQuestionRepository quizQuestions = mock(QuizQuestionRepository.class);
    private final QuizResultRepository results = mock(QuizResultRepository.class);
    private final QuestionOptionRepository options = mock(QuestionOptionRepository.class);
    private final AiTutorMistakeReviewService service = new AiTutorMistakeReviewService(
            attempts, answers, quizQuestions, results, options, new ObjectMapper());

    @Test
    void onlyOwnerWithReleasedWrongChoiceGetsVerifiedSnapshot() {
        UUID studentId = UUID.randomUUID(), courseId = UUID.randomUUID();
        UUID attemptId = UUID.randomUUID(), questionId = UUID.randomUUID();
        User student = new User(); student.setId(studentId);
        Course course = new Course(); course.setId(courseId);
        Enrollment enrollment = new Enrollment(); enrollment.setStudent(student);
        Quiz quiz = new Quiz(); quiz.setCourse(course); quiz.setShowCorrectAnswers(false);
        QuizAttempt attempt = new QuizAttempt(); attempt.setEnrollment(enrollment);
        attempt.setQuiz(quiz); attempt.setStatus(QuizAttemptStatus.SUBMITTED);
        attempt.setSubmittedAt(Instant.now()); attempt.setAttemptNumber(1);
        Question question = new Question(); question.setId(questionId);
        question.setQuestionType(QuestionType.SINGLE_CHOICE);
        question.setQuestionText("Which component carries metadata?");
        QuizAnswer answer = new QuizAnswer(); answer.setQuestion(question);
        answer.setCorrect(false);
        UUID wrongId = UUID.randomUUID();
        answer.setSelectedOptionData("[\"" + wrongId + "\"]");
        QuestionOption wrong = new QuestionOption(); wrong.setId(wrongId);
        wrong.setOptionText("Vector");
        QuestionOption right = new QuestionOption(); right.setId(UUID.randomUUID());
        right.setOptionText("Payload"); right.setCorrect(true);
        answer.setReviewSnapshotHash(
                com.oep.coremodel.quiz.QuizReviewFingerprint.of(question, List.of(wrong, right)));
        QuizQuestion link = new QuizQuestion(); link.setQuestion(question);
        link.setPoints(BigDecimal.ONE);
        QuizResult result = new QuizResult(); result.setFinalScore(BigDecimal.ZERO);
        when(attempts.findById(attemptId)).thenReturn(Optional.of(attempt));
        when(quizQuestions.findByQuiz_IdOrderByPositionAsc(quiz.getId())).thenReturn(List.of(link));
        when(answers.findByAttempt_Id(attemptId)).thenReturn(List.of(answer));
        when(answers.findByAttempt_IdAndQuestion_Id(attemptId, questionId))
                .thenReturn(Optional.of(answer));
        when(results.findByAttempt_Id(attemptId)).thenReturn(Optional.of(result));
        when(options.findByQuestion_IdOrderByPositionAsc(questionId))
                .thenReturn(List.of(wrong, right));

        assertThrows(BusinessException.class, () -> service.releasedWrongChoice(
                UUID.randomUUID(), courseId, attemptId, questionId));
        assertThrows(BusinessException.class, () -> service.releasedWrongChoice(
                studentId, courseId, attemptId, questionId));
        quiz.setShowCorrectAnswers(true);
        var snapshot = service.releasedWrongChoice(studentId, courseId, attemptId, questionId);
        assertEquals(List.of("Vector"), snapshot.get("selected"));
        assertEquals(List.of("Payload"), snapshot.get("correct"));
        verify(options, times(1)).findByQuestion_IdOrderByPositionAsc(questionId);
    }
}
