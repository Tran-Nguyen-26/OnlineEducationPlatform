package com.oep.corelms.qa;

import com.oep.corelms.dto.PaymentStatus;
import com.oep.corelms.dto.admin.BatchInviteCodeRequest;
import com.oep.corelms.dto.admin.CreateAdminRequest;
import com.oep.corelms.dto.admin.CreateStudentRequest;
import com.oep.corelms.dto.admin.CreateTeacherRequest;
import com.oep.corelms.repository.AssignmentGradeRepository;
import com.oep.corelms.repository.AssignmentRepository;
import com.oep.corelms.repository.AssignmentSubmissionRepository;
import com.oep.corelms.repository.AuthIdentityRepository;
import com.oep.corelms.repository.CertificateRepository;
import com.oep.corelms.repository.CompletionWaiverRepository;
import com.oep.corelms.repository.CourseInstructorRepository;
import com.oep.corelms.repository.CourseInviteCodeRepository;
import com.oep.corelms.repository.CourseModuleRepository;
import com.oep.corelms.repository.CoursePrerequisiteRepository;
import com.oep.corelms.repository.CourseRepository;
import com.oep.corelms.repository.CourseSurveyRepository;
import com.oep.corelms.repository.EnrollmentRepository;
import com.oep.corelms.repository.LessonProgressRepository;
import com.oep.corelms.repository.LessonRepository;
import com.oep.corelms.repository.QuizAnswerRepository;
import com.oep.corelms.repository.QuizAttemptRepository;
import com.oep.corelms.repository.QuizQuestionRepository;
import com.oep.corelms.repository.QuizRepository;
import com.oep.corelms.repository.QuizResultRepository;
import com.oep.corelms.repository.RefreshTokenRepository;
import com.oep.corelms.repository.UserProfileRepository;
import com.oep.corelms.repository.UserRepository;
import com.oep.corelms.security.JwtKeyService;
import com.oep.corelms.security.TokenRevocationService;
import com.oep.corelms.service.AdminBulkEnrollmentService;
import com.oep.corelms.service.AdminInviteCodeService;
import com.oep.corelms.service.AdminUserService;
import com.oep.corelms.service.AuditLogService;
import com.oep.corelms.service.BulkEnrollRowService;
import com.oep.corelms.service.CertificateService;
import com.oep.corelms.service.CourseCompletionService;
import com.oep.corelms.service.EnrollmentService;
import com.oep.corelms.service.EventNotifier;
import com.oep.corelms.service.FinalGradeService;
import com.oep.corelms.service.OpenBadgeService;
import com.oep.corelms.service.StudentCourseService;
import com.oep.corelms.service.TuitionPaymentService;
import com.oep.corelms.service.WaitlistService;
import com.oep.coremodel.entity.assignment.Assignment;
import com.oep.coremodel.entity.assignment.AssignmentGrade;
import com.oep.coremodel.entity.assignment.AssignmentSubmission;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.course.CourseInstructor;
import com.oep.coremodel.entity.course.CourseModule;
import com.oep.coremodel.entity.course.CoursePrerequisite;
import com.oep.coremodel.entity.course.Lesson;
import com.oep.coremodel.entity.enrollment.Certificate;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.enrollment.LessonProgress;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.identity.UserProfile;
import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.entity.quiz.QuizAttempt;
import com.oep.coremodel.entity.quiz.QuizQuestion;
import com.oep.coremodel.entity.quiz.QuizResult;
import com.oep.coremodel.entity.registration.CourseInviteCode;
import com.oep.coremodel.enums.AccountStatus;
import com.oep.coremodel.enums.AssignmentStatus;
import com.oep.coremodel.enums.CourseLifecycleStatus;
import com.oep.coremodel.enums.EnrollmentStatus;
import com.oep.coremodel.enums.InviteCodeType;
import com.oep.coremodel.enums.LessonProgressStatus;
import com.oep.coremodel.enums.QuizAttemptStatus;
import com.oep.coremodel.enums.QuizGradingPolicy;
import com.oep.coremodel.enums.QuizType;
import com.oep.coremodel.enums.UserRole;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class EnrollmentCertificateBadgeAndUserServiceUnitTest {

    @Test
    @DisplayName("AdminInviteCodeService, EnrollmentService, BulkEnrollRowService, AdminBulkEnrollmentService, and StudentCourseService cover invite codes, prerequisites, capacity waitlist, extension, withdraw, and catalog")
    void inviteCodesEnrollmentBulkAndCatalogCoverage() {
        CourseRepository courseRepo = mock(CourseRepository.class);
        UserRepository userRepo = mock(UserRepository.class);
        CourseInviteCodeRepository codeRepo = mock(CourseInviteCodeRepository.class);
        EnrollmentRepository enrollmentRepo = mock(EnrollmentRepository.class);
        CoursePrerequisiteRepository prereqRepo = mock(CoursePrerequisiteRepository.class);
        WaitlistService waitlistService = mock(WaitlistService.class);
        AuditLogService audit = mock(AuditLogService.class);
        AuthIdentityRepository authIdentityRepo = mock(AuthIdentityRepository.class);
        UserProfileRepository profileRepo = mock(UserProfileRepository.class);
        CourseInstructorRepository ciRepo = mock(CourseInstructorRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        EventNotifier notifier = mock(EventNotifier.class);

        AdminInviteCodeService inviteService = new AdminInviteCodeService(courseRepo, userRepo, codeRepo);
        EnrollmentService enrollmentService = new EnrollmentService(
                audit, courseRepo, enrollmentRepo, userRepo, codeRepo, prereqRepo, waitlistService, new SimpleMeterRegistry());
        BulkEnrollRowService rowService = new BulkEnrollRowService(
                courseRepo, codeRepo, userRepo, authIdentityRepo, profileRepo, enrollmentRepo, encoder, notifier);
        AdminBulkEnrollmentService bulkService = new AdminBulkEnrollmentService(courseRepo, codeRepo, rowService);
        StudentCourseService studentCourseService = new StudentCourseService(
                courseRepo, enrollmentRepo, ciRepo, profileRepo, prereqRepo);

        UUID courseId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        Course course = QaTestSupport.course(courseId, "NET101", "Networking", CourseLifecycleStatus.PUBLISHED);
        course.setCapacity(1);
        course.setAccessPeriodDays(30);
        User admin = QaTestSupport.user(adminId, "admin@oep.edu", UserRole.ADMIN, AccountStatus.ACTIVE);
        User student = QaTestSupport.user(studentId, "student@oep.edu", UserRole.STUDENT, AccountStatus.ACTIVE);

        when(courseRepo.findById(courseId)).thenReturn(Optional.of(course));
        when(courseRepo.findByIdForUpdate(courseId)).thenReturn(Optional.of(course));
        when(courseRepo.existsById(courseId)).thenReturn(true);
        when(userRepo.getReferenceById(any())).thenReturn(student);
        when(codeRepo.saveAndFlush(any(CourseInviteCode.class))).thenAnswer(inv -> {
            CourseInviteCode c = inv.getArgument(0);
            if (c.getId() == null) c.setId(UUID.randomUUID());
            return c;
        });
        when(codeRepo.saveAllAndFlush(anyList())).thenAnswer(inv -> inv.getArgument(0));

        // EXTENSION without extensionDays > 0 fails
        assertThrows(BusinessException.class, () -> inviteService.generate(
                courseId, null, 10, InviteCodeType.EXTENSION, 0, adminId));

        var gen = inviteService.generate(courseId, Instant.now().plusSeconds(3600), 10, adminId);
        assertEquals(8, gen.code().length());

        var batch = inviteService.batchGenerate(courseId,
                new BatchInviteCodeRequest(3, InviteCodeType.EXTENSION, Instant.now().plusSeconds(3600), 5, 15), adminId);
        assertEquals(3, batch.count());

        CourseInviteCode codeEntity = new CourseInviteCode();
        codeEntity.setId(UUID.randomUUID());
        codeEntity.setCourse(course);
        codeEntity.setCode("ABCD2345");
        codeEntity.setCodeType(InviteCodeType.ENROLLMENT);
        codeEntity.setActive(true);
        codeEntity.setMaxUses(5);
        codeEntity.setUsedCount(1);

        when(codeRepo.findByCourse_IdOrderByCreatedAtDesc(courseId)).thenReturn(List.of(codeEntity));
        assertEquals(1, inviteService.list(courseId).size());
        assertTrue(inviteService.exportCsv(courseId).contains("ABCD2345"));

        when(codeRepo.findByIdAndCourse_Id(codeEntity.getId(), courseId)).thenReturn(Optional.of(codeEntity));
        when(codeRepo.findByIdAndCourseIdForUpdate(codeEntity.getId(), courseId)).thenReturn(Optional.of(codeEntity));
        inviteService.reissue(courseId, codeEntity.getId(), adminId);
        assertFalse(codeEntity.isActive());

        codeEntity.setActive(true);
        inviteService.revoke(courseId, codeEntity.getId(), "Leaked on forum");
        assertEquals("Leaked on forum", codeEntity.getRevokedReason());

        codeEntity.setActive(true);
        inviteService.deactivate(courseId, codeEntity.getId());
        assertFalse(codeEntity.isActive());

        // --- EnrollmentService ---
        codeEntity.setActive(true);
        when(codeRepo.findByCodeForUpdate("ABCD2345")).thenReturn(Optional.of(codeEntity));

        Course prereqCourse = QaTestSupport.course(UUID.randomUUID(), "NET100", "Basics", CourseLifecycleStatus.PUBLISHED);
        CoursePrerequisite prereq = new CoursePrerequisite();
        prereq.setCourse(course);
        prereq.setPrerequisiteCourse(prereqCourse);
        when(prereqRepo.findByCourse_Id(courseId)).thenReturn(List.of(prereq));
        when(enrollmentRepo.existsByCourseIdAndStudentIdAndStatus(prereqCourse.getId(), studentId, EnrollmentStatus.COMPLETED))
                .thenReturn(false).thenReturn(true);

        assertEquals(ErrorCode.PREREQUISITE_NOT_MET, assertThrows(BusinessException.class, () ->
                enrollmentService.enroll(courseId, studentId, "ABCD2345")).getCode());

        when(enrollmentRepo.findByCourseIdAndStudentId(courseId, studentId)).thenReturn(Optional.empty());
        when(enrollmentRepo.countByCourseIdAndStatus(courseId, EnrollmentStatus.ACTIVE)).thenReturn(0L);
        when(enrollmentRepo.save(any(Enrollment.class))).thenAnswer(inv -> {
            Enrollment e = inv.getArgument(0);
            if (e.getId() == null) e.setId(UUID.randomUUID());
            return e;
        });

        var enrolled = enrollmentService.enroll(courseId, studentId, "ABCD2345");
        assertEquals(EnrollmentStatus.ACTIVE, enrolled.status());

        // Extend ARCHIVED_STATIC back to ACTIVE
        Enrollment enrEntity = QaTestSupport.enrollment(enrolled.enrollmentId(), course, student, EnrollmentStatus.ARCHIVED_STATIC);
        CourseInviteCode extCode = new CourseInviteCode();
        extCode.setCourse(course);
        extCode.setCode("EXT99999");
        extCode.setCodeType(InviteCodeType.EXTENSION);
        extCode.setExtensionDays(30);
        extCode.setActive(true);
        when(enrollmentRepo.findByIdForUpdate(enrEntity.getId())).thenReturn(Optional.of(enrEntity));
        when(codeRepo.findByCodeForUpdate("EXT99999")).thenReturn(Optional.of(extCode));

        var extended = enrollmentService.extend(enrEntity.getId(), studentId, "EXT99999");
        assertEquals(EnrollmentStatus.ACTIVE, extended.status());

        // Withdraw triggers waitlist promotion
        when(enrollmentRepo.findById(enrEntity.getId())).thenReturn(Optional.of(enrEntity));
        var withdrawn = enrollmentService.withdraw(enrEntity.getId(), studentId);
        assertEquals(EnrollmentStatus.WITHDRAWN, withdrawn.status());
        verify(waitlistService).promoteNext(courseId);

        // --- BulkEnrollRowService & AdminBulkEnrollmentService ---
        when(codeRepo.findById(codeEntity.getId())).thenReturn(Optional.of(codeEntity));
        when(userRepo.findByEmailIgnoreCase("newstudent@oep.edu")).thenReturn(Optional.empty());
        when(userRepo.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            if (u.getId() == null) u.setId(UUID.randomUUID());
            return u;
        });
        when(encoder.encode(anyString())).thenReturn("hash");

        var bulkRows = bulkService.bulkEnroll(courseId, codeEntity.getId(),
                List.of("bad-email", "newstudent@oep.edu", "newstudent@oep.edu"));
        assertEquals(3, bulkRows.size());
        assertEquals("ERROR", bulkRows.get(0).status());
        assertEquals("CREATED_AND_ENROLLED", bulkRows.get(1).status());
        assertEquals("ERROR", bulkRows.get(2).status());

        // --- StudentCourseService ---
        enrEntity.setStatus(EnrollmentStatus.ACTIVE);
        when(courseRepo.findByLifecycleStatusOrderByCreatedAtDesc(CourseLifecycleStatus.PUBLISHED)).thenReturn(List.of(course));
        when(enrollmentRepo.findByStudentIdOrderByEnrolledAtDesc(studentId)).thenReturn(List.of(enrEntity));
        when(enrollmentRepo.findByCourseIdAndStudentId(courseId, studentId)).thenReturn(Optional.of(enrEntity));
        CourseInstructor ci = new CourseInstructor();
        ci.setCourse(course);
        ci.setInstructor(admin);
        when(ciRepo.findByCourse_IdIn(List.of(courseId))).thenReturn(List.of(ci));
        when(ciRepo.findByCourse_Id(courseId)).thenReturn(List.of(ci));

        assertEquals(1, studentCourseService.listCatalog(studentId).size());
        assertEquals("Networking", studentCourseService.getCourse(courseId, studentId).title());
        assertEquals(1, studentCourseService.myEnrollments(studentId).size());
    }

    @Test
    @DisplayName("OpenBadgeService, FinalGradeService, CertificateService, CourseCompletionService, and AdminUserService cover RS256 W3C VC signing (no email leak), final standing, completion, and root-admin guards")
    void openBadgeFinalGradeCertificateCompletionAndAdminUserCoverage(@TempDir Path tempKeyDir) {
        // Real RSA signing via JwtKeyService on a @TempDir so we never touch ~/.oep/jwt!
        JwtKeyService keyService = new JwtKeyService(new MockEnvironment(), "", "", tempKeyDir.toString(), "");
        OpenBadgeService openBadgeService = new OpenBadgeService(keyService, QaTestSupport.springDefaultObjectMapper());
        ReflectionTestUtils.setField(openBadgeService, "publicBaseUrl", "https://oep.example.edu/");

        Map<String, Object> issuer = openBadgeService.issuerProfile();
        assertEquals("https://oep.example.edu/api/public/open-badges/issuer", issuer.get("id"));

        UUID courseId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        Course course = QaTestSupport.course(courseId, "CRYPTO101", "Cryptography", CourseLifecycleStatus.PUBLISHED);
        course.setFeeAmount(BigDecimal.valueOf(100_000));
        User student = QaTestSupport.user(studentId, "secret.email@oep.edu", UserRole.STUDENT, AccountStatus.ACTIVE);
        Enrollment enrollment = QaTestSupport.enrollment(UUID.randomUUID(), course, student, EnrollmentStatus.ACTIVE);

        // --- FinalGradeService ---
        QuizRepository quizRepo = mock(QuizRepository.class);
        QuizAttemptRepository attemptRepo = mock(QuizAttemptRepository.class);
        QuizResultRepository resultRepo = mock(QuizResultRepository.class);
        QuizQuestionRepository qqRepo = mock(QuizQuestionRepository.class);
        QuizAnswerRepository answerRepo = mock(QuizAnswerRepository.class);
        AssignmentRepository assignRepo = mock(AssignmentRepository.class);
        AssignmentSubmissionRepository subRepo = mock(AssignmentSubmissionRepository.class);
        AssignmentGradeRepository gradeRepo = mock(AssignmentGradeRepository.class);
        CompletionWaiverRepository waiverRepo = mock(CompletionWaiverRepository.class);

        FinalGradeService finalGradeService = new FinalGradeService(
                quizRepo, attemptRepo, resultRepo, qqRepo, answerRepo, assignRepo, subRepo, gradeRepo, waiverRepo);

        Quiz postTest = QaTestSupport.quiz(UUID.randomUUID(), course, QuizType.POST_TEST, 600, 2);
        postTest.setGradingPolicy(QuizGradingPolicy.AVERAGE);
        postTest.setWeightPercent(BigDecimal.valueOf(60));
        QuizAttempt qa = QaTestSupport.attempt(UUID.randomUUID(), postTest, enrollment, QuizAttemptStatus.GRADED, Instant.now());
        QuizQuestion qq = new QuizQuestion();
        qq.setPoints(BigDecimal.TEN);
        QuizResult qr = new QuizResult();
        qr.setFinalScore(BigDecimal.valueOf(9));

        Assignment assign = new Assignment();
        assign.setId(UUID.randomUUID());
        assign.setMaxScore(BigDecimal.valueOf(100));
        assign.setWeightPercent(BigDecimal.valueOf(40));
        AssignmentSubmission sub = new AssignmentSubmission();
        sub.setId(UUID.randomUUID());
        sub.setStatus(AssignmentStatus.GRADED);
        AssignmentGrade grade = new AssignmentGrade();
        grade.setScore(BigDecimal.valueOf(80));

        when(waiverRepo.findByEnrollment_Id(enrollment.getId())).thenReturn(List.of());
        when(quizRepo.findByCourse_IdOrderByCreatedAtDesc(courseId)).thenReturn(List.of(postTest));
        when(attemptRepo.findByQuiz_IdAndEnrollment_IdOrderByAttemptNumberAsc(postTest.getId(), enrollment.getId()))
                .thenReturn(List.of(qa));
        when(qqRepo.findByQuiz_IdOrderByPositionAsc(postTest.getId())).thenReturn(List.of(qq));
        when(resultRepo.findByAttempt_Id(qa.getId())).thenReturn(Optional.of(qr));
        when(assignRepo.findByCourse_IdOrderByCreatedAtDesc(courseId)).thenReturn(List.of(assign));
        when(subRepo.findByAssignment_IdAndEnrollment_Id(assign.getId(), enrollment.getId())).thenReturn(Optional.of(sub));
        when(gradeRepo.findBySubmission_Id(sub.getId())).thenReturn(Optional.of(grade));

        var standing = finalGradeService.standing(course, enrollment);
        assertTrue(standing.passed());
        assertEquals(86.0, standing.finalPercent(), 0.01);

        // --- CertificateService + OpenBadgeService ---
        CertificateRepository certRepo = mock(CertificateRepository.class);
        EnrollmentRepository enrollmentRepo = mock(EnrollmentRepository.class);
        UserProfileRepository profileRepo = mock(UserProfileRepository.class);
        EventNotifier notifier = mock(EventNotifier.class);

        UserProfile profile = new UserProfile();
        profile.setUser(student);
        profile.setFullName("Nguyen Van A");
        when(profileRepo.findById(studentId)).thenReturn(Optional.of(profile));
        when(enrollmentRepo.findById(enrollment.getId())).thenReturn(Optional.of(enrollment));
        when(certRepo.findByEnrollment_Id(enrollment.getId())).thenReturn(Optional.empty());
        when(certRepo.saveAndFlush(any(Certificate.class))).thenAnswer(inv -> {
            Certificate c = inv.getArgument(0);
            if (c.getId() == null) c.setId(UUID.randomUUID());
            return c;
        });

        CertificateService certService = new CertificateService(
                certRepo, enrollmentRepo, profileRepo, finalGradeService, openBadgeService, notifier);

        Certificate issued = certService.issueIfAbsent(enrollment, standing.finalPercent());
        assertNotNull(issued.getOpenBadgeJwt());
        assertTrue(openBadgeService.verifySignature(issued.getOpenBadgeJwt()));
        assertFalse(openBadgeService.verifySignature(issued.getOpenBadgeJwt() + "tampered"));
        // INV-16 / GAP-03: Learner email MUST NOT leak into Open Badge JSON!
        assertFalse(issued.getOpenBadgeJson().contains("secret.email@oep.edu"));

        when(certRepo.findByEnrollment_Id(enrollment.getId())).thenReturn(Optional.of(issued));
        when(certRepo.findByCertificateNumber(issued.getCertificateNumber())).thenReturn(Optional.of(issued));
        assertEquals("secret.email@oep.edu", certService.getForStudent(enrollment.getId(), studentId).studentEmail());
        assertNull(certService.verify(issued.getCertificateNumber()).studentEmail(), "Public verify must omit studentEmail");
        assertNotNull(certService.getBadgeJson(issued.getCertificateNumber()));

        // --- CourseCompletionService ---
        CourseModuleRepository modRepo = mock(CourseModuleRepository.class);
        LessonRepository lessonRepo = mock(LessonRepository.class);
        LessonProgressRepository progRepo = mock(LessonProgressRepository.class);
        CourseSurveyRepository surveyRepo = mock(CourseSurveyRepository.class);
        WaitlistService waitlistService = mock(WaitlistService.class);

        CourseCompletionService completionService = new CourseCompletionService(
                enrollmentRepo, modRepo, lessonRepo, progRepo, surveyRepo, finalGradeService, certService, waitlistService);

        CourseModule mod = new CourseModule();
        mod.setId(UUID.randomUUID());
        Lesson reqLesson = new Lesson();
        reqLesson.setId(UUID.randomUUID());
        reqLesson.setRequired(true);
        LessonProgress lp = new LessonProgress();
        lp.setLesson(reqLesson);
        lp.setStatus(LessonProgressStatus.COMPLETED);

        when(enrollmentRepo.findByCourseIdAndStudentId(courseId, studentId)).thenReturn(Optional.of(enrollment));
        when(enrollmentRepo.save(any(Enrollment.class))).thenAnswer(inv -> inv.getArgument(0));
        when(modRepo.findByCourse_IdOrderByPositionAsc(courseId)).thenReturn(List.of(mod));
        when(lessonRepo.findByModule_IdOrderByPositionAsc(mod.getId())).thenReturn(List.of(reqLesson));
        when(progRepo.findByEnrollmentId(enrollment.getId())).thenReturn(List.of(lp));
        when(surveyRepo.existsByEnrollment_Id(enrollment.getId())).thenReturn(false);

        assertEquals(ErrorCode.COMPLETION_RULE_NOT_MET, assertThrows(BusinessException.class,
                () -> completionService.complete(courseId, studentId)).getCode(),
                "Course completion must require CSAT/NPS survey submission");

        when(surveyRepo.existsByEnrollment_Id(enrollment.getId())).thenReturn(true);

        var statusResp = completionService.status(courseId, studentId);
        assertTrue(statusResp.eligible());
        var completedResp = completionService.complete(courseId, studentId);
        assertTrue(completedResp.completed());
        verify(waitlistService).promoteNext(courseId);

        // --- AdminUserService ---
        UserRepository userRepo = mock(UserRepository.class);
        TokenRevocationService tokenRevocation = mock(TokenRevocationService.class);
        RefreshTokenRepository rtRepo = mock(RefreshTokenRepository.class);
        AuthIdentityRepository authRepo = mock(AuthIdentityRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        CourseInstructorRepository ciRepo = mock(CourseInstructorRepository.class);
        TuitionPaymentService tuitionService = mock(TuitionPaymentService.class);

        AdminUserService adminUserService = new AdminUserService(
                userRepo, tokenRevocation, rtRepo, authRepo, profileRepo, encoder,
                enrollmentRepo, ciRepo, tuitionService, notifier);

        UUID rootId = UUID.randomUUID();
        UUID normalAdminId = UUID.randomUUID();
        User rootAdmin = QaTestSupport.user(rootId, "root@oep.edu", UserRole.ADMIN, AccountStatus.ACTIVE);
        rootAdmin.setRootAdmin(true);
        User normalAdmin = QaTestSupport.user(normalAdminId, "subadmin@oep.edu", UserRole.ADMIN, AccountStatus.ACTIVE);

        when(userRepo.findById(rootId)).thenReturn(Optional.of(rootAdmin));
        when(userRepo.findById(normalAdminId)).thenReturn(Optional.of(normalAdmin));
        when(userRepo.findById(studentId)).thenReturn(Optional.of(student));
        when(userRepo.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            if (u.getId() == null) u.setId(UUID.randomUUID());
            return u;
        });

        // Non-root admin cannot create another ADMIN
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(BusinessException.class, () ->
                adminUserService.createAdmin(new CreateAdminRequest("a2@oep.edu", "Admin 2"), normalAdminId)).getCode());

        assertNotNull(adminUserService.createAdmin(new CreateAdminRequest("a2@oep.edu", "Admin 2"), rootId).temporaryPassword());
        assertNotNull(adminUserService.createTeacher(new CreateTeacherRequest("t1@oep.edu", "Teacher 1")).temporaryPassword());
        assertNotNull(adminUserService.createStudent(new CreateStudentRequest("s1@oep.edu", "Student 1")).temporaryPassword());

        when(userRepo.search(any(), any(), anyString(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(student)));
        assertEquals(1, adminUserService.search("secret", UserRole.STUDENT, AccountStatus.ACTIVE, 0, 20).total());

        when(enrollmentRepo.findByStudentIdOrderByEnrolledAtDesc(studentId)).thenReturn(List.of(enrollment));
        when(tuitionService.totalPaid(enrollment.getId())).thenReturn(BigDecimal.ZERO);
        when(tuitionService.status(any(), any())).thenReturn(PaymentStatus.UNPAID);
        assertEquals("Nguyen Van A", adminUserService.detail(studentId).fullName());

        when(userRepo.findAll()).thenReturn(List.of(student));
        assertEquals(1, adminUserService.list(null, null).size());

        // Status guards: self-modify, root-admin protected, non-root modifying admin, and disabling student
        assertEquals(ErrorCode.CANNOT_MODIFY_SELF, assertThrows(BusinessException.class, () ->
                adminUserService.updateStatus(normalAdminId, AccountStatus.DISABLED, normalAdminId)).getCode());
        assertEquals(ErrorCode.ROOT_ADMIN_PROTECTED, assertThrows(BusinessException.class, () ->
                adminUserService.updateStatus(rootId, AccountStatus.DISABLED, normalAdminId)).getCode());

        var disabledStudent = adminUserService.updateStatus(studentId, AccountStatus.DISABLED, normalAdminId);
        assertEquals(AccountStatus.DISABLED, disabledStudent.accountStatus());
        verify(tokenRevocation).revokeAllAccessTokens(studentId);
    }
}
