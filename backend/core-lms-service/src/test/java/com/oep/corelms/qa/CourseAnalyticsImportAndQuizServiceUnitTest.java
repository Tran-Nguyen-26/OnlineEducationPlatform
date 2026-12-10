package com.oep.corelms.qa;

import com.oep.corelms.dto.admin.AddFromBankRequest;
import com.oep.corelms.dto.admin.AddQuestionRequest;
import com.oep.corelms.dto.admin.CreateCourseRequest;
import com.oep.corelms.dto.admin.CreateQuizRequest;
import com.oep.corelms.dto.admin.ImportStructureRequest;
import com.oep.corelms.dto.admin.OptionInput;
import com.oep.corelms.dto.admin.PublishValidationResponse;
import com.oep.corelms.dto.admin.QuestionTransferItem;
import com.oep.corelms.dto.admin.UpdateCourseRequest;
import com.oep.corelms.dto.admin.UpdateQuizRequest;
import com.oep.corelms.repository.AssignmentRepository;
import com.oep.corelms.repository.CourseInstructorRepository;
import com.oep.corelms.repository.CourseModuleRepository;
import com.oep.corelms.repository.CourseRepository;
import com.oep.corelms.repository.LearningOutcomeRepository;
import com.oep.corelms.repository.LessonCompletionRuleRepository;
import com.oep.corelms.repository.LessonContentRepository;
import com.oep.corelms.repository.LessonRepository;
import com.oep.corelms.repository.QuestionBankRepository;
import com.oep.corelms.repository.QuestionOptionRepository;
import com.oep.corelms.repository.QuestionRepository;
import com.oep.corelms.repository.QuizAnswerRepository;
import com.oep.corelms.repository.QuizAttemptRepository;
import com.oep.corelms.repository.QuizQuestionRepository;
import com.oep.corelms.repository.QuizRepository;
import com.oep.corelms.repository.QuizResultRepository;
import com.oep.corelms.repository.SubjectRepository;
import com.oep.corelms.repository.UserRepository;
import com.oep.corelms.security.AiTutorAssertionIssuer;
import com.oep.corelms.service.AdminCourseImportService;
import com.oep.corelms.service.AdminCourseService;
import com.oep.corelms.service.AdminLearningOutcomeService;
import com.oep.corelms.service.AdminQuizQuestionService;
import com.oep.corelms.service.AdminQuizService;
import com.oep.corelms.service.AiTutorIndexOutbox;
import com.oep.corelms.service.AuditLogService;
import com.oep.corelms.service.CourseAnalyticsService;
import com.oep.corelms.service.CoursePublishValidationService;
import com.oep.corelms.service.FastTrackEvaluationService;
import com.oep.corelms.service.QuestionBankTransferService;
import com.oep.corelms.service.WaitlistService;
import com.oep.coremodel.entity.assignment.Assignment;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.course.CourseModule;
import com.oep.coremodel.entity.course.LearningOutcome;
import com.oep.coremodel.entity.course.Lesson;
import com.oep.coremodel.entity.course.LessonContent;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.quiz.Question;
import com.oep.coremodel.entity.quiz.QuestionBank;
import com.oep.coremodel.entity.quiz.QuestionOption;
import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.entity.quiz.QuizAnswer;
import com.oep.coremodel.entity.quiz.QuizAttempt;
import com.oep.coremodel.entity.quiz.QuizQuestion;
import com.oep.coremodel.entity.quiz.QuizQuestionId;
import com.oep.coremodel.entity.quiz.QuizResult;
import com.oep.coremodel.enums.AccountStatus;
import com.oep.coremodel.enums.BloomLevel;
import com.oep.coremodel.enums.ContentType;
import com.oep.coremodel.enums.CourseLifecycleStatus;
import com.oep.coremodel.enums.EnrollmentStatus;
import com.oep.coremodel.enums.LearningMode;
import com.oep.coremodel.enums.QuestionType;
import com.oep.coremodel.enums.QuizAttemptStatus;
import com.oep.coremodel.enums.QuizGradingPolicy;
import com.oep.coremodel.enums.QuizType;
import com.oep.coremodel.enums.UploadStatus;
import com.oep.coremodel.enums.UserRole;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class CourseAnalyticsImportAndQuizServiceUnitTest {

    @Test
    @DisplayName("CourseAnalyticsService computes drop-off, Hake learning gain buckets, LO mastery, CSAT/NPS, and remote AI FinOps")
    void courseAnalyticsServiceAllMetrics() {
        CourseRepository courseRepo = mock(CourseRepository.class);
        CourseInstructorRepository ciRepo = mock(CourseInstructorRepository.class);
        EntityManager em = mock(EntityManager.class);
        AiTutorAssertionIssuer issuer = mock(AiTutorAssertionIssuer.class);
        when(issuer.issueIndexer(any())).thenReturn("idx-assertion");

        RestClient.Builder realFinOpsBuilder = RestClient.builder().baseUrl("http://ai-finops.local");
        MockRestServiceServer finOpsServer = MockRestServiceServer.bindTo(realFinOpsBuilder).build();
        RestClient boundFinOpsClient = realFinOpsBuilder.build();
        RestClient.Builder rcBuilder = mock(RestClient.Builder.class);
        when(rcBuilder.baseUrl(anyString())).thenReturn(rcBuilder);
        when(rcBuilder.requestFactory(any())).thenReturn(rcBuilder);
        when(rcBuilder.build()).thenReturn(boundFinOpsClient);

        CourseAnalyticsService analyticsService = new CourseAnalyticsService(
                courseRepo, ciRepo, em, QaTestSupport.springDefaultObjectMapper(),
                rcBuilder, issuer, true, "http://ai-finops.local");

        UUID courseId = UUID.randomUUID();
        UUID instructorId = UUID.randomUUID();
        Course course = QaTestSupport.course(courseId, "DATA101", "Data Science", CourseLifecycleStatus.PUBLISHED);
        when(courseRepo.findById(courseId)).thenReturn(Optional.of(course));
        when(ciRepo.existsByCourse_IdAndInstructor_Id(courseId, instructorId)).thenReturn(false).thenReturn(true);

        // Unauthorized instructor rejected
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(BusinessException.class, () ->
                analyticsService.getCourseAnalytics(courseId, instructorId, "INSTRUCTOR")).getCode());

        // Mock the 6 native queries in order
        Query enrolledQuery = mock(Query.class);
        when(enrolledQuery.setParameter(anyString(), any())).thenReturn(enrolledQuery);
        when(enrolledQuery.getSingleResult()).thenReturn(10L);

        Query dropOffQuery = mock(Query.class);
        when(dropOffQuery.setParameter(anyString(), any())).thenReturn(dropOffQuery);
        when(dropOffQuery.getResultList()).thenReturn(List.<Object[]>of(
                new Object[]{UUID.randomUUID(), "Mod 1", "Lesson 1", 9L, 7L, 85.4}));

        Query gainQuery = mock(Query.class);
        when(gainQuery.setParameter(anyString(), any())).thenReturn(gainQuery);
        when(gainQuery.getResultList()).thenReturn(List.of(
                new Object[]{UUID.randomUUID(), 50.0, 40.0},
                new Object[]{UUID.randomUUID(), 40.0, 50.0},
                new Object[]{UUID.randomUUID(), 40.0, 70.0},
                new Object[]{UUID.randomUUID(), 30.0, 85.0}));

        Query loQuery = mock(Query.class);
        when(loQuery.setParameter(anyString(), any())).thenReturn(loQuery);
        when(loQuery.getResultList()).thenReturn(List.of(
                new Object[]{UUID.randomUUID().toString(), "LO-1", "Outcome 1", "APPLY", 5L, 20L, 18L},
                new Object[]{UUID.randomUUID(), "LO-2", "Outcome 2", "ANALYZE", 4L, 10L, 7L},
                new Object[]{UUID.randomUUID(), "LO-3", "Outcome 3", null, 3L, 10L, 3L}));

        Query csatQuery = mock(Query.class);
        when(csatQuery.setParameter(anyString(), any())).thenReturn(csatQuery);
        when(csatQuery.getSingleResult()).thenReturn(new Object[]{10L, 4.6, 7L, 2L, 1L});

        Query commentsQuery = mock(Query.class);
        when(commentsQuery.setParameter(anyString(), any())).thenReturn(commentsQuery);
        when(commentsQuery.getResultList()).thenReturn(List.<Object[]>of(
                new Object[]{UUID.randomUUID(), 5, 10, "Great course!", Timestamp.from(Instant.now())}));

        Query mistakeFinOpsQuery = mock(Query.class);
        when(mistakeFinOpsQuery.setParameter(anyString(), any())).thenReturn(mistakeFinOpsQuery);
        when(mistakeFinOpsQuery.getSingleResult()).thenReturn(new Object[]{12L, 150L, 18000L});

        when(em.createNativeQuery(anyString())).thenReturn(
                enrolledQuery, dropOffQuery, gainQuery, loQuery, csatQuery, commentsQuery, mistakeFinOpsQuery);

        finOpsServer.expect(requestTo("http://ai-finops.local/internal/v1/ai/courses/" + courseId + "/finops"))
                .andRespond(withSuccess("""
                        {
                          "totalTurns": 120,
                          "answeredTurns": 110,
                          "abstainedTurns": 7,
                          "fallbackTurns": 3,
                          "inputTokens": 45000,
                          "outputTokens": 25000,
                          "estimatedCostUsd": 0.42,
                          "avgLatencyMs": 820.5,
                          "p95LatencyMs": 1450.0,
                          "daily": [{"date":"2026-12-06","turns":25,"inputTokens":9000,"outputTokens":5000,"estimatedCostUsd":0.09}]
                        }
                        """, MediaType.APPLICATION_JSON));

        var resp = analyticsService.getCourseAnalytics(courseId, instructorId, "INSTRUCTOR");
        assertEquals(70.0, resp.lessonDropOff().get(0).completionRate());
        assertEquals(4L, resp.learningGain().pairedStudentCount());
        assertEquals("HIGH", resp.loMasteryMap().get(0).masteryLevel());
        assertEquals("MEDIUM", resp.loMasteryMap().get(1).masteryLevel());
        assertEquals("LOW", resp.loMasteryMap().get(2).masteryLevel());
        assertEquals(60.0, resp.csatNps().npsScore());
        assertEquals(120L, resp.aiFinOps().totalTurns());
        assertEquals(18000L, resp.aiFinOps().estimatedSavedTokens());
        finOpsServer.verify();
    }

    @Test
    @DisplayName("AdminCourseImportService, CoursePublishValidationService, and AdminCourseService cover bulk structure import, two-layer publish validation, and lifecycle transitions")
    void courseImportPublishValidationAndAdminCourseCoverage() {
        CourseRepository courseRepo = mock(CourseRepository.class);
        LearningOutcomeRepository loRepo = mock(LearningOutcomeRepository.class);
        CourseModuleRepository moduleRepo = mock(CourseModuleRepository.class);
        LessonRepository lessonRepo = mock(LessonRepository.class);
        LessonCompletionRuleRepository ruleRepo = mock(LessonCompletionRuleRepository.class);
        LessonContentRepository contentRepo = mock(LessonContentRepository.class);
        UserRepository userRepo = mock(UserRepository.class);
        AuditLogService audit = mock(AuditLogService.class);
        AiTutorIndexOutbox outbox = mock(AiTutorIndexOutbox.class);

        AdminCourseImportService importService = new AdminCourseImportService(
                courseRepo, loRepo, moduleRepo, lessonRepo, ruleRepo, contentRepo, userRepo, audit);
        ReflectionTestUtils.setField(importService, "aiIndexOutbox", outbox);

        UUID courseId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        Course course = QaTestSupport.course(courseId, "ARCH101", "Architecture", CourseLifecycleStatus.DRAFT);
        User admin = QaTestSupport.user(adminId, "admin@oep.edu", UserRole.ADMIN, AccountStatus.ACTIVE);
        course.setCreatedBy(admin);

        when(courseRepo.findById(courseId)).thenReturn(Optional.of(course));
        when(userRepo.getReferenceById(adminId)).thenReturn(admin);

        LearningOutcome existingLo = new LearningOutcome();
        existingLo.setId(UUID.randomUUID());
        existingLo.setCode("LO-EXIST");
        when(loRepo.findByCourse_IdOrderByPositionAsc(courseId)).thenReturn(List.of(existingLo));
        when(loRepo.save(any(LearningOutcome.class))).thenAnswer(inv -> {
            LearningOutcome l = inv.getArgument(0);
            l.setId(UUID.randomUUID());
            return l;
        });
        when(moduleRepo.save(any(CourseModule.class))).thenAnswer(inv -> inv.getArgument(0));
        when(lessonRepo.save(any(Lesson.class))).thenAnswer(inv -> inv.getArgument(0));
        when(contentRepo.save(any(LessonContent.class))).thenAnswer(inv -> inv.getArgument(0));

        assertThrows(BusinessException.class, () -> importService.importStructure(courseId, adminId,
                new ImportStructureRequest(List.of(), List.of())));

        var importReq = new ImportStructureRequest(
                List.of(
                        new ImportStructureRequest.LearningOutcomeItem("lo-exist", "Dup", null, BloomLevel.REMEMBER, 0),
                        new ImportStructureRequest.LearningOutcomeItem("LO-NEW", "Design", "Desc", BloomLevel.UNDERSTAND, 1)),
                List.of(new ImportStructureRequest.ModuleItem("Module 1", "Desc", 0, List.of(
                        new ImportStructureRequest.LessonItem("Lesson 1", "Desc", 0, true, "LO-NEW", List.of(
                                new ImportStructureRequest.ContentItem(ContentType.TEXT, "T1", 0, "Markdown", null, "LO-NEW"),
                                new ImportStructureRequest.ContentItem(ContentType.LINK, "L1", 1, null, "https://oep.edu", null),
                                new ImportStructureRequest.ContentItem(ContentType.VIDEO, "V1", 2, null, null, null)))))));

        var importRes = importService.importStructure(courseId, adminId, importReq);
        assertEquals(1, importRes.createdOutcomes());
        assertEquals(1, importRes.skippedDuplicates());
        assertEquals(3, importRes.createdContents());

        // --- CoursePublishValidationService ---
        QuizRepository quizRepo = mock(QuizRepository.class);
        QuizQuestionRepository qqRepo = mock(QuizQuestionRepository.class);
        AssignmentRepository assignRepo = mock(AssignmentRepository.class);
        CourseInstructorRepository ciRepo = mock(CourseInstructorRepository.class);

        CoursePublishValidationService validationService = new CoursePublishValidationService(
                courseRepo, moduleRepo, lessonRepo, contentRepo, quizRepo, qqRepo, assignRepo, ciRepo, loRepo);

        // Case 1: Empty course + unbalanced weights + insufficient instructors + uncovered LO -> multiple errors
        Quiz postTest = QaTestSupport.quiz(UUID.randomUUID(), course, QuizType.POST_TEST, 600, 2);
        postTest.setWeightPercent(BigDecimal.valueOf(60));
        Assignment hw = new Assignment();
        hw.setId(UUID.randomUUID());
        hw.setTitle("HW 1");
        hw.setWeightPercent(null); // missing weight while postTest has weight!

        when(moduleRepo.findByCourse_IdOrderByPositionAsc(courseId)).thenReturn(List.of());
        when(lessonRepo.findByModule_Course_Id(courseId)).thenReturn(List.of());
        when(contentRepo.findByLesson_Module_Course_Id(courseId)).thenReturn(List.of());
        when(quizRepo.findByCourse_IdOrderByCreatedAtDesc(courseId)).thenReturn(List.of(postTest));
        when(assignRepo.findByCourse_IdOrderByCreatedAtDesc(courseId)).thenReturn(List.of(hw));
        when(ciRepo.countDistinctActiveInstructorsForCourseOrSubject(courseId, course.getSubject().getId())).thenReturn(1L);

        PublishValidationResponse invalidRes = validationService.validate(courseId);
        assertFalse(invalidRes.valid());
        assertTrue(invalidRes.errors().size() >= 6);

        // --- AdminCourseService ---
        SubjectRepository subjectRepo = mock(SubjectRepository.class);
        WaitlistService waitlistService = mock(WaitlistService.class);
        CoursePublishValidationService mockPublishVal = mock(CoursePublishValidationService.class);

        AdminCourseService adminCourseService = new AdminCourseService(courseRepo, subjectRepo, userRepo, lessonRepo);
        ReflectionTestUtils.setField(adminCourseService, "aiIndexOutbox", outbox);
        ReflectionTestUtils.setField(adminCourseService, "lessonContents", contentRepo);
        ReflectionTestUtils.setField(adminCourseService, "waitlistService", waitlistService);
        ReflectionTestUtils.setField(adminCourseService, "publishValidation", mockPublishVal);

        when(subjectRepo.findById(course.getSubject().getId())).thenReturn(Optional.of(course.getSubject()));
        when(courseRepo.saveAndFlush(any(Course.class))).thenAnswer(inv -> {
            Course c = inv.getArgument(0);
            if (c.getId() == null) c.setId(courseId);
            return c;
        });

        Instant start = Instant.now();
        assertThrows(BusinessException.class, () -> adminCourseService.create(adminId,
                new CreateCourseRequest(course.getSubject().getId(), "Bad Dates", null, 30, start, start.minusSeconds(60), LearningMode.FREE_NAVIGATION, null, 50, 70)));

        var createdCourse = adminCourseService.create(adminId,
                new CreateCourseRequest(course.getSubject().getId(), "Architecture", "Desc", 20, start, start.plusSeconds(86400), LearningMode.SEQUENTIAL, BigDecimal.ZERO, 60, 70, 90));
        assertEquals("Architecture", createdCourse.title());

        course.setCapacity(20);
        course.setVersion(1L);
        when(courseRepo.findAllByOrderByCreatedAtDesc()).thenReturn(List.of(course));
        assertEquals(1, adminCourseService.list().size());
        assertEquals(courseId, adminCourseService.get(courseId).id());

        // Stale version rejected, capacity expansion triggers waitlist promotion
        assertEquals(ErrorCode.STALE_VERSION, assertThrows(BusinessException.class, () -> adminCourseService.update(courseId,
                new UpdateCourseRequest(course.getSubject().getId(), "Arch", "Desc", 50, start, start.plusSeconds(86400), LearningMode.SEQUENTIAL, BigDecimal.ZERO, 60, 70, 0L))).getCode());

        adminCourseService.update(courseId,
                new UpdateCourseRequest(course.getSubject().getId(), "Arch v2", "Desc", 50, start, start.plusSeconds(86400), LearningMode.SEQUENTIAL, BigDecimal.ZERO, 60, 70, 1L, 120));
        verify(waitlistService).promoteAvailable(courseId);

        // Status transitions: back to DRAFT forbidden, publish fails on invalid validation, succeeds when valid
        assertEquals(ErrorCode.INVALID_STATE_TRANSITION, assertThrows(BusinessException.class, () ->
                adminCourseService.updateStatus(courseId, CourseLifecycleStatus.DRAFT)).getCode());

        when(mockPublishVal.validate(courseId)).thenReturn(invalidRes);
        assertEquals(ErrorCode.PUBLISH_VALIDATION_FAILED, assertThrows(BusinessException.class, () ->
                adminCourseService.updateStatus(courseId, CourseLifecycleStatus.PUBLISHED)).getCode());

        when(mockPublishVal.validate(courseId)).thenReturn(new PublishValidationResponse(true, true, List.of(), List.of(), List.of()));
        var published = adminCourseService.updateStatus(courseId, CourseLifecycleStatus.PUBLISHED);
        assertEquals(CourseLifecycleStatus.PUBLISHED, published.lifecycleStatus());
    }

    @Test
    @DisplayName("AdminQuizService, AdminQuizQuestionService, QuestionBankTransferService, and FastTrackEvaluationService cover quiz authoring, bank CSV/JSON transfer, and 85% PRE_TEST exemptions")
    void quizAuthoringBankTransferAndFastTrackCoverage() {
        CourseRepository courseRepo = mock(CourseRepository.class);
        CourseModuleRepository moduleRepo = mock(CourseModuleRepository.class);
        LessonRepository lessonRepo = mock(LessonRepository.class);
        LessonContentRepository contentRepo = mock(LessonContentRepository.class);
        QuizRepository quizRepo = mock(QuizRepository.class);
        QuizQuestionRepository qqRepo = mock(QuizQuestionRepository.class);
        QuestionRepository questionRepo = mock(QuestionRepository.class);
        QuestionOptionRepository optionRepo = mock(QuestionOptionRepository.class);
        QuestionBankRepository bankRepo = mock(QuestionBankRepository.class);
        UserRepository userRepo = mock(UserRepository.class);
        LearningOutcomeRepository loRepo = mock(LearningOutcomeRepository.class);
        AdminLearningOutcomeService loService = mock(AdminLearningOutcomeService.class);

        AdminQuizService quizService = new AdminQuizService(courseRepo, moduleRepo, lessonRepo, quizRepo, qqRepo, userRepo);
        AdminQuizQuestionService quizQuestionService = new AdminQuizQuestionService(
                quizService, questionRepo, optionRepo, qqRepo, userRepo, bankRepo, quizRepo);
        ReflectionTestUtils.setField(quizQuestionService, "learningOutcomeService", loService);

        QuestionBankTransferService transferService = new QuestionBankTransferService(
                courseRepo, bankRepo, questionRepo, optionRepo, userRepo);
        ReflectionTestUtils.setField(transferService, "learningOutcomes", loRepo);

        UUID courseId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        Course course = QaTestSupport.course(courseId, "QUIZ101", "Quizzes", CourseLifecycleStatus.PUBLISHED);
        User admin = QaTestSupport.user(adminId, "admin@oep.edu", UserRole.ADMIN, AccountStatus.ACTIVE);
        when(courseRepo.findById(courseId)).thenReturn(Optional.of(course));
        when(userRepo.getReferenceById(adminId)).thenReturn(admin);
        when(quizRepo.saveAndFlush(any(Quiz.class))).thenAnswer(inv -> {
            Quiz q = inv.getArgument(0);
            if (q.getId() == null) q.setId(UUID.randomUUID());
            return q;
        });

        // PRE_TEST enforces maxAttempts == 1
        assertEquals(ErrorCode.VALIDATION_FAILED, assertThrows(BusinessException.class, () ->
                quizService.create(courseId, adminId, new CreateQuizRequest(
                        "Pre", null, null, 600, null, 3, QuizGradingPolicy.HIGHEST, true, true, true, false, null, QuizType.PRE_TEST, null))).getCode());

        var createdQuiz = quizService.create(courseId, adminId, new CreateQuizRequest(
                "Post Test", "Final", null, 1200, null, 2, QuizGradingPolicy.HIGHEST, true, true, true, false, null, QuizType.POST_TEST, BigDecimal.valueOf(100)));
        assertEquals("Post Test", createdQuiz.title());

        Quiz quizEntity = QaTestSupport.quiz(createdQuiz.id(), course, QuizType.POST_TEST, 1200, 2);
        quizEntity.setVersion(0L);
        when(quizRepo.findById(quizEntity.getId())).thenReturn(Optional.of(quizEntity));
        when(quizRepo.findByCourse_IdOrderByCreatedAtDesc(courseId)).thenReturn(List.of(quizEntity));

        assertEquals(1, quizService.list(courseId).size());
        quizService.update(quizEntity.getId(), new UpdateQuizRequest(
                "Post Test v2", "Final", null, 1500, null, 3, QuizGradingPolicy.LATEST, false, false, true, true, null, 0L, QuizType.POST_TEST, BigDecimal.valueOf(100)));
        quizService.setLocked(quizEntity.getId(), true);
        assertThrows(BusinessException.class, () -> quizService.delete(quizEntity.getId()));
        quizService.setLocked(quizEntity.getId(), false);

        // Add question, validation errors, bank adoption, addFromBank, removeQuestion, deleteFromBank
        assertThrows(BusinessException.class, () -> quizQuestionService.addQuestion(quizEntity.getId(), adminId,
                new AddQuestionRequest(QuestionType.SINGLE_CHOICE, "Q?", null, List.of(new OptionInput("Only 1", true, 1)), 1, BigDecimal.ONE)));
        assertThrows(BusinessException.class, () -> quizQuestionService.addQuestion(quizEntity.getId(), adminId,
                new AddQuestionRequest(QuestionType.KEYWORD_FILL, "Fill?", "  ", null, 1, BigDecimal.ONE)));

        QuestionBank bank = new QuestionBank();
        bank.setId(UUID.randomUUID());
        bank.setCourse(course);
        when(bankRepo.findFirstByCourse_IdOrderByCreatedAtAsc(courseId)).thenReturn(Optional.of(bank));
        when(questionRepo.save(any(Question.class))).thenAnswer(inv -> {
            Question q = inv.getArgument(0);
            if (q.getId() == null) q.setId(UUID.randomUUID());
            return q;
        });
        when(optionRepo.save(any(QuestionOption.class))).thenAnswer(inv -> {
            QuestionOption o = inv.getArgument(0);
            o.setId(UUID.randomUUID());
            return o;
        });
        when(qqRepo.save(any(QuizQuestion.class))).thenAnswer(inv -> inv.getArgument(0));

        var addedQ = quizQuestionService.addQuestion(quizEntity.getId(), adminId,
                new AddQuestionRequest(QuestionType.SINGLE_CHOICE, "2+2?", null,
                        List.of(new OptionInput("4", true, 1), new OptionInput("5", false, 2)), 1, BigDecimal.valueOf(5)));
        assertEquals("2+2?", addedQ.questionText());

        Question qEntity = QaTestSupport.questionInCourseBank(addedQ.questionId(), course, "2+2?");
        qEntity.setQuestionBank(bank);
        qEntity.setQuestionType(QuestionType.SINGLE_CHOICE);
        QuizQuestion link = new QuizQuestion();
        link.setId(new QuizQuestionId(quizEntity.getId(), qEntity.getId()));
        link.setQuiz(quizEntity);
        link.setQuestion(qEntity);
        link.setPoints(BigDecimal.valueOf(5));

        when(questionRepo.findById(qEntity.getId())).thenReturn(Optional.of(qEntity));
        when(questionRepo.findByQuestionBank_IdOrderByCreatedAtDesc(bank.getId())).thenReturn(List.of(qEntity));
        when(qqRepo.findByQuiz_IdOrderByPositionAsc(quizEntity.getId())).thenReturn(List.of(link));
        assertEquals(1, quizQuestionService.list(quizEntity.getId()).size());
        assertEquals(1, quizQuestionService.bank(courseId).size());

        when(qqRepo.findByQuiz_IdAndQuestion_Id(quizEntity.getId(), qEntity.getId())).thenReturn(Optional.empty());
        quizQuestionService.addFromBank(quizEntity.getId(), new AddFromBankRequest(qEntity.getId(), 2, BigDecimal.TEN));

        when(qqRepo.findByQuiz_IdAndQuestion_Id(quizEntity.getId(), qEntity.getId())).thenReturn(Optional.of(link));
        quizQuestionService.removeQuestion(quizEntity.getId(), qEntity.getId());

        when(qqRepo.countByQuestion_Id(qEntity.getId())).thenReturn(0L);
        quizQuestionService.deleteFromBank(qEntity.getId());

        // QuestionBankTransferService CSV roundtrip & importItems
        LearningOutcome lo = new LearningOutcome();
        lo.setId(UUID.randomUUID());
        lo.setCode("LO-CSV");
        when(loRepo.findByCourse_IdOrderByPositionAsc(courseId)).thenReturn(List.of(lo));

        List<QuestionTransferItem> toExport = List.of(
                new QuestionTransferItem(QuestionType.SINGLE_CHOICE, "CSV Question, \"quoted\"", null,
                        List.of(new OptionInput("Opt A", true, 1), new OptionInput("Opt B", false, 2)), BloomLevel.APPLY, "LO-CSV"),
                new QuestionTransferItem(QuestionType.KEYWORD_FILL, "Port of HTTPS?", "443", List.of(), BloomLevel.REMEMBER, null));
        String csv = transferService.toCsv(toExport);
        List<QuestionTransferItem> parsed = transferService.fromCsv(csv);
        assertEquals(2, parsed.size());

        var importResult = transferService.importItems(courseId, adminId, List.of(
                parsed.get(0),
                parsed.get(1),
                new QuestionTransferItem(QuestionType.SINGLE_CHOICE, "Bad options", null, List.of(new OptionInput("Only 1", true, 1)))));
        assertEquals(2, importResult.imported());
        assertEquals(1, importResult.skipped());

        // FastTrackEvaluationService: per-LO >=85% exemption
        QuizAttemptRepository attemptRepo = mock(QuizAttemptRepository.class);
        QuizResultRepository resultRepo = mock(QuizResultRepository.class);
        QuizAnswerRepository answerRepo = mock(QuizAnswerRepository.class);
        FastTrackEvaluationService fastTrack = new FastTrackEvaluationService(
                quizRepo, attemptRepo, resultRepo, qqRepo, answerRepo, moduleRepo, lessonRepo, contentRepo);

        User student = QaTestSupport.user(UUID.randomUUID(), "ft@oep.edu", UserRole.STUDENT, AccountStatus.ACTIVE);
        Enrollment enr = QaTestSupport.enrollment(UUID.randomUUID(), course, student, EnrollmentStatus.ACTIVE);
        Quiz preTest = QaTestSupport.quiz(UUID.randomUUID(), course, QuizType.PRE_TEST, 600, 1);
        qEntity.setLearningOutcome(lo);
        QuizQuestion preQq = new QuizQuestion();
        preQq.setQuiz(preTest);
        preQq.setQuestion(qEntity);
        preQq.setPoints(BigDecimal.TEN);

        QuizAttempt preAttempt = QaTestSupport.attempt(UUID.randomUUID(), preTest, enr, QuizAttemptStatus.GRADED, Instant.now());
        QuizResult preRes = new QuizResult();
        preRes.setFinalScore(BigDecimal.valueOf(9));
        QuizAnswer preAns = new QuizAnswer();
        preAns.setQuestion(qEntity);
        preAns.setAwardedScore(BigDecimal.valueOf(9));

        CourseModule mod = new CourseModule();
        mod.setId(UUID.randomUUID());
        Lesson matchingLesson = new Lesson();
        matchingLesson.setId(UUID.randomUUID());
        matchingLesson.setLearningOutcome(lo);
        matchingLesson.setPosition(1);

        when(quizRepo.findByCourse_IdOrderByCreatedAtDesc(courseId)).thenReturn(List.of(preTest));
        when(attemptRepo.findByQuiz_IdAndEnrollment_IdOrderByAttemptNumberAsc(preTest.getId(), enr.getId()))
                .thenReturn(List.of(preAttempt));
        when(resultRepo.findByAttempt_Id(preAttempt.getId())).thenReturn(Optional.of(preRes));
        when(qqRepo.findByQuiz_IdOrderByPositionAsc(preTest.getId())).thenReturn(List.of(preQq));
        when(answerRepo.findByAttempt_Id(preAttempt.getId())).thenReturn(List.of(preAns));
        when(moduleRepo.findByCourse_IdOrderByPositionAsc(courseId)).thenReturn(List.of(mod));
        when(lessonRepo.findByModule_IdOrderByPositionAsc(mod.getId())).thenReturn(List.of(matchingLesson));

        var evaluation = fastTrack.evaluate(enr);
        assertTrue(evaluation.isExempt(matchingLesson.getId()));
        assertEquals(preTest.getId(), evaluation.sourceQuizFor(matchingLesson.getId()));
    }
}
