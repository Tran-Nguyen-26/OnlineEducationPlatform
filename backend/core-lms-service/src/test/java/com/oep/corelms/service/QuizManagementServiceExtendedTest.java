package com.oep.corelms.service;

import com.oep.corelms.dto.quiz.QuizDtos;
import com.oep.corelms.repository.CourseInstructorRepository;
import com.oep.corelms.repository.CourseRepository;
import com.oep.corelms.repository.LessonRepository;
import com.oep.corelms.repository.QuestionBankRepository;
import com.oep.corelms.repository.QuestionOptionRepository;
import com.oep.corelms.repository.QuestionRepository;
import com.oep.corelms.repository.QuizAttemptRepository;
import com.oep.corelms.repository.QuizQuestionRepository;
import com.oep.corelms.repository.QuizRepository;
import com.oep.corelms.repository.QuizResultRepository;
import com.oep.corelms.repository.UserRepository;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.course.CourseInstructor;
import com.oep.coremodel.entity.course.CourseModule;
import com.oep.coremodel.entity.course.Lesson;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.quiz.Question;
import com.oep.coremodel.entity.quiz.QuestionBank;
import com.oep.coremodel.entity.quiz.QuestionOption;
import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.entity.quiz.QuizAttempt;
import com.oep.coremodel.entity.quiz.QuizQuestion;
import com.oep.coremodel.entity.quiz.QuizResult;
import com.oep.coremodel.enums.CourseInstructorRole;
import com.oep.coremodel.enums.CourseLifecycleStatus;
import com.oep.coremodel.enums.QuestionType;
import com.oep.coremodel.enums.QuizGradingPolicy;
import com.oep.coremodel.enums.UserRole;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class QuizManagementServiceExtendedTest {

    @Mock private QuizRepository quizRepository;
    @Mock private QuestionBankRepository questionBankRepository;
    @Mock private QuestionRepository questionRepository;
    @Mock private QuestionOptionRepository questionOptionRepository;
    @Mock private QuizQuestionRepository quizQuestionRepository;
    @Mock private QuizAttemptRepository quizAttemptRepository;
    @Mock private QuizResultRepository quizResultRepository;
    @Mock private CourseRepository courseRepository;
    @Mock private LessonRepository lessonRepository;
    @Mock private UserRepository userRepository;
    @Mock private CourseInstructorRepository courseInstructorRepository;

    private QuizManagementService service;

    private final UUID ownerId = UUID.randomUUID();
    private final UUID adminId = UUID.randomUUID();
    private final UUID courseId = UUID.randomUUID();
    private User owner;
    private User admin;
    private Course course;

    @BeforeEach
    void setUp() {
        service = new QuizManagementService(
                quizRepository, questionBankRepository, questionRepository, questionOptionRepository,
                quizQuestionRepository, quizAttemptRepository, quizResultRepository,
                courseRepository, lessonRepository, userRepository, courseInstructorRepository);

        owner = new User();
        owner.setId(ownerId);
        owner.setRole(UserRole.INSTRUCTOR);

        admin = new User();
        admin.setId(adminId);
        admin.setRole(UserRole.ADMIN);

        course = new Course();
        course.setId(courseId);
        course.setTitle("Course 1");
        course.setLifecycleStatus(CourseLifecycleStatus.DRAFT);

        CourseInstructor ci = new CourseInstructor();
        ci.setInstructor(owner);
        ci.setCourseRole(CourseInstructorRole.OWNER);

        lenient().when(userRepository.findById(ownerId)).thenReturn(Optional.of(owner));
        lenient().when(userRepository.findById(adminId)).thenReturn(Optional.of(admin));
        lenient().when(courseRepository.findById(courseId)).thenReturn(Optional.of(course));
        lenient().when(courseInstructorRepository.findByIdCourseIdAndIdInstructorId(courseId, ownerId))
                .thenReturn(Optional.of(ci));
    }

    @Test
    void quizAndBankCrud_coverListGetUpdateAndDeleteHappyPaths() {
        UUID quizId = UUID.randomUUID();
        UUID lessonId = UUID.randomUUID();
        CourseModule mod = new CourseModule();
        mod.setCourse(course);
        Lesson lesson = new Lesson();
        lesson.setId(lessonId);
        lesson.setModule(mod);

        Quiz quiz = new Quiz();
        quiz.setId(quizId);
        quiz.setCourse(course);
        quiz.setTitle("Midterm");
        quiz.setMaxAttempts(2);
        quiz.setGradingPolicy(QuizGradingPolicy.HIGHEST);
        quiz.setLocked(false);

        when(quizRepository.findByCourseId(courseId, PageRequest.of(0, 10)))
                .thenReturn(new PageImpl<>(List.of(quiz), PageRequest.of(0, 10), 1));
        assertThat(service.listQuizzes(ownerId, courseId, 1, 10).items()).hasSize(1);

        when(quizRepository.findByIdAndCourseId(quizId, courseId)).thenReturn(Optional.of(quiz));
        assertThat(service.getQuiz(ownerId, courseId, quizId).title()).isEqualTo("Midterm");

        when(quizRepository.findByIdAndCourseIdForUpdate(quizId, courseId)).thenReturn(Optional.of(quiz));
        when(lessonRepository.findById(lessonId)).thenReturn(Optional.of(lesson));
        when(quizRepository.save(any(Quiz.class))).thenAnswer(inv -> inv.getArgument(0));

        QuizDtos.QuizResponse updated = service.updateQuiz(ownerId, courseId, quizId,
                new QuizDtos.UpdateQuizRequest("Final Exam", "Updated desc", lessonId, "BANK", 1800,
                        Instant.now().plusSeconds(3600), 3, QuizGradingPolicy.LATEST, true, true, true, false));
        assertThat(updated.title()).isEqualTo("Final Exam");
        assertThat(updated.lessonId()).isEqualTo(lessonId);
        assertThat(updated.gradingPolicy()).isEqualTo(QuizGradingPolicy.LATEST);

        // Question bank lifecycle
        UUID bankId = UUID.randomUUID();
        when(questionBankRepository.save(any(QuestionBank.class))).thenAnswer(inv -> {
            QuestionBank b = inv.getArgument(0);
            if (b.getId() == null) b.setId(bankId);
            return b;
        });
        QuizDtos.BankResponse createdBank = service.createQuestionBank(
                ownerId, courseId, new QuizDtos.CreateBankRequest("Chapter 1 Bank"));
        assertThat(createdBank.name()).isEqualTo("Chapter 1 Bank");

        QuestionBank bank = new QuestionBank();
        bank.setId(bankId);
        bank.setCourse(course);
        bank.setName("Chapter 1 Bank");
        when(questionBankRepository.findByCourseId(courseId, PageRequest.of(0, 10)))
                .thenReturn(new PageImpl<>(List.of(bank), PageRequest.of(0, 10), 1));
        when(questionBankRepository.findByIdAndCourseId(bankId, courseId)).thenReturn(Optional.of(bank));

        assertThat(service.listQuestionBanks(ownerId, courseId, 1, 10).items()).hasSize(1);
        assertThat(service.getQuestionBank(ownerId, courseId, bankId).id()).isEqualTo(bankId);
        assertThat(service.updateQuestionBank(ownerId, courseId, bankId,
                new QuizDtos.UpdateBankRequest("Renamed Bank")).name()).isEqualTo("Renamed Bank");

        when(questionRepository.existsByQuestionBankId(bankId)).thenReturn(false);
        assertThat(service.deleteQuestionBank(ownerId, courseId, bankId).success()).isTrue();
        verify(questionBankRepository).delete(bank);
    }

    @Test
    void questionCrudReorderResultsAdjustScoreAndAdminList_coverRemainingBranches() {
        UUID quizId = UUID.randomUUID();
        UUID q1Id = UUID.randomUUID();
        UUID q2Id = UUID.randomUUID();

        Quiz quiz = new Quiz();
        quiz.setId(quizId);
        quiz.setCourse(course);
        quiz.setTitle("Quiz A");
        quiz.setLocked(false);

        Question q1 = new Question();
        q1.setId(q1Id);
        q1.setQuestionType(QuestionType.MULTIPLE_CHOICE);
        q1.setQuestionText("Select all JVM languages");

        Question q2 = new Question();
        q2.setId(q2Id);
        q2.setQuestionType(QuestionType.SINGLE_CHOICE);
        q2.setQuestionText("2 + 2 = ?");

        QuizQuestion qq1 = new QuizQuestion();
        qq1.setQuiz(quiz);
        qq1.setQuestion(q1);
        qq1.setPoints(BigDecimal.valueOf(5));
        qq1.setPosition(0);

        QuizQuestion qq2 = new QuizQuestion();
        qq2.setQuiz(quiz);
        qq2.setQuestion(q2);
        qq2.setPoints(BigDecimal.valueOf(5));
        qq2.setPosition(1);

        when(quizRepository.findByIdAndCourseId(quizId, courseId)).thenReturn(Optional.of(quiz));
        when(quizRepository.findByIdAndCourseIdForUpdate(quizId, courseId)).thenReturn(Optional.of(quiz));

        // Validation errors on MULTIPLE_CHOICE (0 correct)
        assertThatThrownBy(() -> service.createQuestion(ownerId, courseId, quizId,
                new QuizDtos.CreateQuestionRequest(QuestionType.MULTIPLE_CHOICE, "Bad MC", null, null, BigDecimal.ONE, null,
                        List.of(new QuizDtos.OptionRequest("A", false, 0), new QuizDtos.OptionRequest("B", false, 1)))))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);

        // List & get questions
        when(quizQuestionRepository.findByQuizIdOrderByPositionAsc(quizId, PageRequest.of(0, 10)))
                .thenReturn(new PageImpl<>(List.of(qq1), PageRequest.of(0, 10), 1));
        when(questionOptionRepository.findByQuestionIdOrderByPositionAsc(q1Id)).thenReturn(List.of());
        assertThat(service.listQuestions(ownerId, courseId, quizId, 1, 10).items()).hasSize(1);

        when(quizQuestionRepository.findByQuizIdAndQuestionId(quizId, q1Id)).thenReturn(Optional.of(qq1));
        assertThat(service.getQuestion(ownerId, courseId, quizId, q1Id).id()).isEqualTo(q1Id);

        // Update question with new options
        when(questionOptionRepository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));
        when(questionRepository.save(any(Question.class))).thenAnswer(inv -> inv.getArgument(0));
        when(quizQuestionRepository.save(any(QuizQuestion.class))).thenAnswer(inv -> inv.getArgument(0));

        QuizDtos.QuestionResponse updatedQ = service.updateQuestion(ownerId, courseId, quizId, q1Id,
                new QuizDtos.UpdateQuestionRequest(QuestionType.MULTIPLE_CHOICE, "Updated JVM langs", null, null,
                        BigDecimal.TEN, 0,
                        List.of(new QuizDtos.OptionRequest("Java", true, 0),
                                new QuizDtos.OptionRequest("Kotlin", true, 1))));
        assertThat(updatedQ.questionText()).isEqualTo("Updated JVM langs");
        assertThat(updatedQ.options()).hasSize(2);

        // Reorder via items list & empty request check
        when(quizQuestionRepository.findByQuizIdOrderByPositionAsc(quizId)).thenReturn(List.of(qq1, qq2));
        assertThatThrownBy(() -> service.reorderQuestions(ownerId, courseId, quizId,
                new QuizDtos.ReorderRequest(null, null)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.QUESTION_ORDER_INVALID);

        QuizDtos.ReorderResponse reorderResp = service.reorderQuestions(ownerId, courseId, quizId,
                new QuizDtos.ReorderRequest(null, List.of(
                        new QuizDtos.ReorderItem(q2Id, 0),
                        new QuizDtos.ReorderItem(q1Id, 1))));
        assertThat(reorderResp.orderedIds()).containsExactly(q2Id, q1Id);

        // Delete standalone question (deletes question & options) vs bank question (preserves question)
        when(quizQuestionRepository.existsByQuestionId(q1Id)).thenReturn(false);
        assertThat(service.deleteQuestion(ownerId, courseId, quizId, q1Id).success()).isTrue();
        verify(questionRepository).delete(q1);

        QuestionBank bank = new QuestionBank();
        bank.setId(UUID.randomUUID());
        q2.setQuestionBank(bank);
        when(quizQuestionRepository.findByQuizIdAndQuestionId(quizId, q2Id)).thenReturn(Optional.of(qq2));
        when(quizQuestionRepository.existsByQuestionId(q2Id)).thenReturn(false);
        service.deleteQuestion(ownerId, courseId, quizId, q2Id);
        verify(questionRepository, never()).delete(q2);

        // Results & adjustScore happy path
        UUID resultId = UUID.randomUUID();
        QuizAttempt attempt = new QuizAttempt();
        attempt.setId(UUID.randomUUID());
        QuizResult qr = new QuizResult();
        qr.setId(resultId);
        qr.setAttempt(attempt);
        qr.setAutoScore(BigDecimal.valueOf(7));
        qr.setFinalScore(BigDecimal.valueOf(7));

        when(quizResultRepository.findByQuizId(quizId, PageRequest.of(0, 10)))
                .thenReturn(new PageImpl<>(List.of(qr), PageRequest.of(0, 10), 1));
        assertThat(service.listResults(ownerId, courseId, quizId, 1, 10).items()).hasSize(1);

        when(quizResultRepository.findByIdAndQuizId(resultId, quizId)).thenReturn(Optional.of(qr));
        when(quizQuestionRepository.sumPointsByQuizId(quizId)).thenReturn(BigDecimal.TEN);
        when(quizResultRepository.save(any(QuizResult.class))).thenAnswer(inv -> inv.getArgument(0));

        QuizDtos.QuizResultResponse adjusted = service.adjustScore(ownerId, courseId, quizId, resultId,
                new QuizDtos.AdjustScoreRequest(BigDecimal.valueOf(8.5), "Regraded bonus question"));
        assertThat(adjusted.finalScore()).isEqualByComparingTo("8.5");
        assertThat(adjusted.adjustedBy()).isEqualTo(ownerId);

        // Admin list all quizzes happy path
        when(quizRepository.findAllAdmin(courseId, PageRequest.of(0, 20)))
                .thenReturn(new PageImpl<>(List.of(quiz), PageRequest.of(0, 20), 1));
        when(quizRepository.countAttemptsByQuizId(quizId)).thenReturn(14L);
        QuizDtos.AdminQuizPage adminPage = service.adminListAllQuizzes(adminId, courseId, 1, 20);
        assertThat(adminPage.items()).hasSize(1);
        assertThat(adminPage.items().get(0).totalAttempts()).isEqualTo(14L);
    }
}
