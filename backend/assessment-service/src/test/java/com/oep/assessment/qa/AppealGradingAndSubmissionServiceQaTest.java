package com.oep.assessment.qa;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.oep.assessment.dto.*;
import com.oep.assessment.repository.*;
import com.oep.assessment.service.*;
import com.oep.coremodel.entity.assignment.*;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.course.CourseInstructor;
import com.oep.coremodel.entity.course.Subject;
import com.oep.coremodel.entity.enrollment.CompletionWaiver;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.enrollment.GradeAppeal;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.identity.UserProfile;
import com.oep.coremodel.entity.quiz.*;
import com.oep.coremodel.enums.*;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AppealGradingAndSubmissionServiceQaTest {

    private AuditTrail audit;
    private NotificationPublisher notifications;
    private ObjectMapper mapper;
    private PlatformTransactionManager txManager;

    private Subject subject;
    private Course course;
    private User student;
    private User instructor1;
    private User instructor2;
    private User rootAdmin;
    private User regularAdmin;
    private Enrollment enrollment;

    @BeforeEach
    void setUp() {
        audit = mock(AuditTrail.class);
        notifications = mock(NotificationPublisher.class);
        mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

        subject = new Subject();
        subject.setId(UUID.randomUUID());
        subject.setName("Computer Science");

        course = new Course();
        course.setId(UUID.randomUUID());
        course.setSubject(subject);
        course.setTitle("Distributed Systems");
        course.setLifecycleStatus(CourseLifecycleStatus.PUBLISHED);
        course.setQuizWeightPercent(40);
        course.setPassingPercent(70);

        student = new User();
        student.setId(UUID.randomUUID());
        student.setEmail("learner@oep.local");
        student.setRole(UserRole.STUDENT);

        instructor1 = new User();
        instructor1.setId(UUID.randomUUID());
        instructor1.setEmail("inst1@oep.local");
        instructor1.setRole(UserRole.INSTRUCTOR);
        instructor1.setAccountStatus(AccountStatus.ACTIVE);

        instructor2 = new User();
        instructor2.setId(UUID.randomUUID());
        instructor2.setEmail("inst2@oep.local");
        instructor2.setRole(UserRole.INSTRUCTOR);
        instructor2.setAccountStatus(AccountStatus.ACTIVE);

        rootAdmin = new User();
        rootAdmin.setId(UUID.randomUUID());
        rootAdmin.setEmail("root@oep.local");
        rootAdmin.setRole(UserRole.ADMIN);
        rootAdmin.setRootAdmin(true);
        rootAdmin.setAccountStatus(AccountStatus.ACTIVE);

        regularAdmin = new User();
        regularAdmin.setId(UUID.randomUUID());
        regularAdmin.setEmail("admin2@oep.local");
        regularAdmin.setRole(UserRole.ADMIN);
        regularAdmin.setRootAdmin(false);
        regularAdmin.setAccountStatus(AccountStatus.ACTIVE);

        enrollment = new Enrollment();
        enrollment.setId(UUID.randomUUID());
        enrollment.setCourse(course);
        enrollment.setStudent(student);
        enrollment.setStatus(EnrollmentStatus.ACTIVE);
    }

    @Test
    @SuppressWarnings("unchecked")
    void appealServiceCoversWindowIndependentInstructorRootFallbackAndHighDeltaAlert() {
        GradeAppealRepository appeals = mock(GradeAppealRepository.class);
        EnrollmentRepository enrollments = mock(EnrollmentRepository.class);
        AssignmentSubmissionRepository submissions = mock(AssignmentSubmissionRepository.class);
        AssignmentGradeRepository grades = mock(AssignmentGradeRepository.class);
        QuizAttemptRepository attempts = mock(QuizAttemptRepository.class);
        QuizAnswerRepository quizAnswers = mock(QuizAnswerRepository.class);
        QuizResultRepository quizResults = mock(QuizResultRepository.class);
        QuizQuestionRepository quizQuestions = mock(QuizQuestionRepository.class);
        CourseInstructorRepository courseInstructors = mock(CourseInstructorRepository.class);
        UserRepository users = mock(UserRepository.class);
        UserProfileRepository userProfiles = mock(UserProfileRepository.class);
        EntityManager em = mock(EntityManager.class);

        AppealService service = new AppealService(
                audit, appeals, enrollments, submissions, grades, attempts,
                quizAnswers, quizResults, quizQuestions, courseInstructors,
                users, userProfiles, notifications, mapper);
        ReflectionTestUtils.setField(service, "em", em);

        TypedQuery<String> metaQuery = mock(TypedQuery.class);
        when(em.createQuery(anyString(), eq(String.class))).thenReturn(metaQuery);
        when(metaQuery.setParameter(anyString(), any())).thenReturn(metaQuery);
        when(metaQuery.setMaxResults(anyInt())).thenReturn(metaQuery);
        when(metaQuery.getResultList()).thenReturn(List.of("{\"deltaPercent\":\"25.00\",\"highDeltaAlert\":true}"));

        when(appeals.save(any(GradeAppeal.class))).thenAnswer(inv -> {
            GradeAppeal a = inv.getArgument(0);
            if (a.getId() == null) a.setId(UUID.randomUUID());
            return a;
        });

        Assignment assignment = new Assignment();
        assignment.setId(UUID.randomUUID());
        assignment.setCourse(course);
        assignment.setTitle("Raft Paper Essay");
        assignment.setMaxScore(new BigDecimal("100.00"));
        assignment.setBlindGrading(true);

        AssignmentSubmission sub = new AssignmentSubmission();
        sub.setId(UUID.randomUUID());
        sub.setAssignment(assignment);
        sub.setEnrollment(enrollment);
        sub.setStatus(AssignmentStatus.GRADED);

        AssignmentGrade grade = new AssignmentGrade();
        grade.setId(UUID.randomUUID());
        grade.setSubmission(sub);
        grade.setScore(new BigDecimal("60.00"));
        grade.setGradedBy(instructor1);
        grade.setGradedAt(Instant.now().minus(Duration.ofDays(8))); // > 7 days!

        when(submissions.findById(sub.getId())).thenReturn(Optional.of(sub));
        when(submissions.findByIdForUpdate(sub.getId())).thenReturn(Optional.of(sub));
        when(grades.findBySubmission_Id(sub.getId())).thenReturn(Optional.of(grade));

        // 1. Expired > 7-day window rejected
        assertThatThrownBy(() -> service.create(student.getId(),
                new AppealDtos.CreateRequest("ASSIGNMENT_SUBMISSION", sub.getId(), "Please recheck")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("7 ngày");

        // 2. Within 7-day window + sole instructor -> notifies Root Admin fallback
        grade.setGradedAt(Instant.now().minus(Duration.ofDays(2)));
        CourseInstructor ci1 = new CourseInstructor();
        ci1.setCourse(course);
        ci1.setInstructor(instructor1);
        when(courseInstructors.findByCourse_Subject_Id(subject.getId())).thenReturn(List.of(ci1));
        when(users.findByRole(UserRole.ADMIN)).thenReturn(List.of(rootAdmin, regularAdmin));

        AppealDtos.AppealResponse created = service.create(student.getId(),
                new AppealDtos.CreateRequest("ASSIGNMENT_SUBMISSION", sub.getId(), " Rubric criterion 2 missed "));
        assertThat(created.status()).isEqualTo("OPEN");
        verify(notifications).send(eq(rootAdmin.getId()), eq("APPEAL_CREATED"), anyString(), anyString(), anyString(), eq(course.getId()));

        // 3. Resolve rules when TWO instructors exist on subject:
        CourseInstructor ci2 = new CourseInstructor();
        ci2.setCourse(course);
        ci2.setInstructor(instructor2);
        when(courseInstructors.findByCourse_Subject_Id(subject.getId())).thenReturn(List.of(ci1, ci2));

        GradeAppeal appealEntity = new GradeAppeal();
        appealEntity.setId(created.id());
        appealEntity.setEnrollment(enrollment);
        appealEntity.setCourseId(course.getId());
        appealEntity.setTargetType("ASSIGNMENT_SUBMISSION");
        appealEntity.setTargetId(sub.getId());
        appealEntity.setTargetTitle(assignment.getTitle());
        appealEntity.setReason("Recheck");
        appealEntity.setStatus("OPEN");
        when(appeals.findByIdForUpdate(appealEntity.getId())).thenReturn(Optional.of(appealEntity));
        when(users.findById(rootAdmin.getId())).thenReturn(Optional.of(rootAdmin));
        when(users.findById(regularAdmin.getId())).thenReturn(Optional.of(regularAdmin));
        when(users.getReferenceById(any())).thenReturn(instructor2);

        // First grader blocked
        assertThatThrownBy(() -> service.resolve(appealEntity.getId(), instructor1.getId(), "INSTRUCTOR",
                new AppealDtos.ResolveRequest(true, "OK", new BigDecimal("85.00"))))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getCode()).isEqualTo(ErrorCode.FORBIDDEN));

        // Root Admin blocked while independent instructor2 exists!
        assertThatThrownBy(() -> service.resolve(appealEntity.getId(), rootAdmin.getId(), "ADMIN",
                new AppealDtos.ResolveRequest(true, "OK", new BigDecimal("85.00"))))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getCode()).isEqualTo(ErrorCode.FORBIDDEN));

        // Independent instructor2 accepts with +25% delta (60 -> 85 out of 100 > 15%) -> highDeltaAlert = true!
        sub.setStatus(AssignmentStatus.PENDING_REGRADE);
        AppealDtos.AppealResponse resolved = service.resolve(appealEntity.getId(), instructor2.getId(), "INSTRUCTOR",
                new AppealDtos.ResolveRequest(true, " Criterion 2 awarded ", new BigDecimal("85.00")));
        assertThat(resolved.status()).isEqualTo("ACCEPTED");
        assertThat(resolved.highDeltaAlert()).isTrue();
        assertThat(resolved.deltaPercent()).isEqualByComparingTo("25.00");
        assertThat(sub.getStatus()).isEqualTo(AssignmentStatus.GRADED);
        verify(notifications, atLeastOnce()).send(eq(rootAdmin.getId()), eq("APPEAL_HIGH_DELTA"), anyString(), anyString(), anyString(), eq(course.getId()));

        // 4. Quiz appeal + Root Admin fallback when ONLY instructor1 teaches subject
        Quiz quiz = new Quiz();
        quiz.setId(UUID.randomUUID());
        quiz.setCourse(course);
        quiz.setTitle("Midterm");
        QuizQuestion qq = new QuizQuestion();
        qq.setQuiz(quiz);
        Question q = new Question();
        q.setId(UUID.randomUUID());
        qq.setQuestion(q);
        qq.setPoints(new BigDecimal("20.00"));
        when(quizQuestions.findByQuiz_IdOrderByPositionAsc(quiz.getId())).thenReturn(List.of(qq));

        QuizAttempt qa = new QuizAttempt();
        qa.setId(UUID.randomUUID());
        qa.setQuiz(quiz);
        qa.setEnrollment(enrollment);
        qa.setAttemptNumber(1);
        qa.setStatus(QuizAttemptStatus.SUBMITTED);
        qa.setSubmittedAt(Instant.now().minusSeconds(3600));
        QuizResult qRes = new QuizResult();
        qRes.setAttempt(qa);
        qRes.setFinalScore(new BigDecimal("15.00"));
        qRes.setAdjustedBy(instructor1);
        when(attempts.findById(qa.getId())).thenReturn(Optional.of(qa));
        when(quizResults.findByAttempt_Id(qa.getId())).thenReturn(Optional.of(qRes));
        when(courseInstructors.findByCourse_Subject_Id(subject.getId())).thenReturn(List.of(ci1));

        AppealDtos.AppealResponse quizAppeal = service.create(student.getId(),
                new AppealDtos.CreateRequest("QUIZ_ATTEMPT", qa.getId(), "Essay point"));
        GradeAppeal qaEntity = new GradeAppeal();
        qaEntity.setId(quizAppeal.id());
        qaEntity.setEnrollment(enrollment);
        qaEntity.setCourseId(course.getId());
        qaEntity.setTargetType("QUIZ_ATTEMPT");
        qaEntity.setTargetId(qa.getId());
        qaEntity.setTargetTitle("Midterm");
        qaEntity.setStatus("OPEN");
        when(appeals.findByIdForUpdate(qaEntity.getId())).thenReturn(Optional.of(qaEntity));

        // Non-root admin blocked even when sole instructor
        assertThatThrownBy(() -> service.resolve(qaEntity.getId(), regularAdmin.getId(), "ADMIN",
                new AppealDtos.ResolveRequest(false, "Rejected", null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getCode()).isEqualTo(ErrorCode.FORBIDDEN));

        // Root Admin fallback succeeds!
        AppealDtos.AppealResponse fallbackResolved = service.resolve(qaEntity.getId(), rootAdmin.getId(), "ADMIN",
                new AppealDtos.ResolveRequest(true, "Adjusted by Root Admin", new BigDecimal("17.00")));
        assertThat(fallbackResolved.status()).isEqualTo("ACCEPTED");
        assertThat(fallbackResolved.highDeltaAlert()).isFalse(); // 2/20 = 10% <= 15%

        // mine() and forStaff()
        when(appeals.findByEnrollment_Student_IdOrderByCreatedAtDesc(student.getId())).thenReturn(List.of(appealEntity));
        when(appeals.findAllByOrderByCreatedAtDesc()).thenReturn(List.of(qaEntity));
        when(courseInstructors.findByInstructor_Id(instructor1.getId())).thenReturn(List.of(ci1));
        when(appeals.findBySubjectIdsOrderByCreatedAtDesc(anyList())).thenReturn(List.of(appealEntity));

        assertThat(service.mine(student.getId())).hasSize(1);
        assertThat(service.forStaff(rootAdmin.getId(), "ADMIN")).hasSize(1);
        assertThat(service.forStaff(instructor1.getId(), "INSTRUCTOR")).hasSize(1);
    }

    @Test
    void assignmentSubmissionServiceCoversTextResubmitUploadCompletionAndViewAccess() {
        AssignmentRepository assignments = mock(AssignmentRepository.class);
        AssignmentSubmissionRepository submissions = mock(AssignmentSubmissionRepository.class);
        SubmissionFileRepository submissionFiles = mock(SubmissionFileRepository.class);
        AssignmentGradeRepository assignmentGrades = mock(AssignmentGradeRepository.class);
        AssignmentGradeRubricScoreRepository gradeRubricScores = mock(AssignmentGradeRubricScoreRepository.class);
        GradeAppealRepository appeals = mock(GradeAppealRepository.class);
        EnrollmentRepository enrollments = mock(EnrollmentRepository.class);
        StorageService storage = mock(StorageService.class);
        EssayDocumentValidator validator = mock(EssayDocumentValidator.class);
        CourseInstructorRepository courseInstructors = mock(CourseInstructorRepository.class);
        UserProfileRepository userProfiles = mock(UserProfileRepository.class);

        AssignmentSubmissionService service = new AssignmentSubmissionService(
                audit, assignments, submissions, submissionFiles, assignmentGrades,
                gradeRubricScores, appeals, enrollments, storage, validator,
                notifications, courseInstructors, userProfiles, txManager);

        Assignment assignment = new Assignment();
        assignment.setId(UUID.randomUUID());
        assignment.setCourse(course);
        assignment.setTitle("Capstone Design");
        assignment.setMaxSubmissions(2);
        assignment.setAllowText(true);
        assignment.setAllowFiles(true);
        assignment.setAllowLateSubmission(true);
        assignment.setDeadline(Instant.now().minusSeconds(60)); // late but allowed!

        when(assignments.findById(assignment.getId())).thenReturn(Optional.of(assignment));
        when(assignments.findByCourse_IdOrderByCreatedAtDesc(course.getId())).thenReturn(List.of(assignment));
        when(enrollments.findByCourseIdAndStudentId(course.getId(), student.getId())).thenReturn(Optional.of(enrollment));
        CourseInstructor ci = new CourseInstructor();
        ci.setCourse(course);
        ci.setInstructor(instructor1);
        when(courseInstructors.findByCourse_Id(course.getId())).thenReturn(List.of(ci));

        when(submissions.save(any(AssignmentSubmission.class))).thenAnswer(inv -> {
            AssignmentSubmission s = inv.getArgument(0);
            if (s.getId() == null) s.setId(UUID.randomUUID());
            return s;
        });

        // 1. listForCourse & first late text submission
        assertThat(service.listForCourse(course.getId(), student.getId())).hasSize(1);
        MySubmissionResponse subResp1 = service.submitText(assignment.getId(), student.getId(), "Initial draft");
        assertThat(subResp1.late()).isTrue();
        assertThat(subResp1.status()).isEqualTo(AssignmentStatus.SUBMITTED);

        // 2. Resubmit after graded + expired claim clears claim & transitions to PENDING_REGRADE
        AssignmentSubmission existing = new AssignmentSubmission();
        existing.setId(subResp1.id());
        existing.setAssignment(assignment);
        existing.setEnrollment(enrollment);
        existing.setSubmissionCount(1);
        existing.setStatus(AssignmentStatus.CLAIMED);
        existing.setClaimedBy(instructor1);
        existing.setClaimExpiresAt(Instant.now().minusSeconds(10)); // expired!
        AssignmentGrade existingGrade = new AssignmentGrade();
        existingGrade.setId(UUID.randomUUID());
        existingGrade.setScore(new BigDecimal("70.00"));
        when(submissions.findByAssignment_IdAndEnrollment_Id(assignment.getId(), enrollment.getId()))
                .thenReturn(Optional.of(existing));
        when(assignmentGrades.findBySubmission_Id(existing.getId())).thenReturn(Optional.of(existingGrade));

        Optional<MySubmissionResponse> fetched = service.getMySubmission(assignment.getId(), student.getId());
        assertThat(fetched).isPresent();
        assertThat(fetched.get().status()).isEqualTo(AssignmentStatus.PENDING_REGRADE);

        MySubmissionResponse resub = service.submitText(assignment.getId(), student.getId(), "Revised draft");
        assertThat(resub.submissionCount()).isEqualTo(2);
        assertThat(resub.status()).isEqualTo(AssignmentStatus.PENDING_REGRADE);

        // 3. Request file upload & complete upload (happy path + validation failure cleanup)
        existing.setStatus(AssignmentStatus.SUBMITTED);
        when(submissions.findById(existing.getId())).thenReturn(Optional.of(existing));
        when(storage.newObjectKey("report.pdf")).thenReturn("submissions/u/report.pdf");
        when(storage.presignUpload("submissions/u/report.pdf", "application/pdf")).thenReturn("https://s3/put");
        when(submissionFiles.save(any(SubmissionFile.class))).thenAnswer(inv -> {
            SubmissionFile f = inv.getArgument(0);
            if (f.getId() == null) f.setId(UUID.randomUUID());
            return f;
        });

        UploadUrlResponse uploadUrl = service.requestFileUploadUrl(existing.getId(), student.getId(),
                new RequestFileUploadRequest("report.pdf", "application/pdf", 5000L));
        assertThat(uploadUrl.uploadUrl()).isEqualTo("https://s3/put");

        SubmissionFile pendingFile = new SubmissionFile();
        pendingFile.setId(uploadUrl.fileId());
        pendingFile.setSubmission(existing);
        pendingFile.setObjectKey("submissions/u/report.pdf");
        pendingFile.setFileName("report.pdf");
        pendingFile.setUploadStatus(UploadStatus.PENDING);
        when(submissionFiles.findById(pendingFile.getId())).thenReturn(Optional.of(pendingFile));
        when(storage.inspectObject("submissions/u/report.pdf"))
                .thenReturn(new StorageService.StoredObjectInfo(5000L, "application/pdf"));
        when(storage.getObjectBytes(eq("submissions/u/report.pdf"), anyLong())).thenReturn(new byte[]{1, 2, 3});
        when(validator.validate(eq("report.pdf"), any()))
                .thenReturn(new EssayDocumentValidator.ValidationResult(120, 750));

        SubmissionFileResponse completed = service.completeFileUpload(
                pendingFile.getId(), student.getId(), new CompleteFileUploadRequest(5000L));
        assertThat(completed.uploadStatus()).isEqualTo(UploadStatus.AVAILABLE);
        assertThat(completed.extractedWordCount()).isEqualTo(120);

        // File view URL access checks: owner, appeal-subject instructor, and unauthorized user
        when(storage.presignView("submissions/u/report.pdf")).thenReturn("https://s3/view");
        assertThat(service.getFileViewUrl(pendingFile.getId(), student.getId(), "STUDENT")).isEqualTo("https://s3/view");

        when(courseInstructors.existsByCourse_Subject_IdAndInstructor_Id(subject.getId(), instructor2.getId())).thenReturn(true);
        when(appeals.existsByTargetTypeAndTargetIdAndStatus("ASSIGNMENT_SUBMISSION", existing.getId(), "OPEN")).thenReturn(true);
        assertThat(service.getFileViewUrl(pendingFile.getId(), instructor2.getId(), "INSTRUCTOR")).isEqualTo("https://s3/view");

        assertThatThrownBy(() -> service.getFileViewUrl(pendingFile.getId(), UUID.randomUUID(), "STUDENT"))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getCode()).isEqualTo(ErrorCode.FORBIDDEN));

        // Validation failure during completeFileUpload deletes S3 object
        pendingFile.setUploadStatus(UploadStatus.PENDING);
        when(validator.validate(eq("report.pdf"), any()))
                .thenThrow(new BusinessException(ErrorCode.VALIDATION_FAILED, "Scan PDF rejected"));
        assertThatThrownBy(() -> service.completeFileUpload(
                pendingFile.getId(), student.getId(), new CompleteFileUploadRequest(5000L)))
                .isInstanceOf(BusinessException.class);
        verify(storage).deleteObject("submissions/u/report.pdf");
    }

    @Test
    void teacherGradingServiceCoversClaimHeartbeatReleaseRubricAndVersionLocking() {
        AssignmentRepository assignments = mock(AssignmentRepository.class);
        AssignmentSubmissionRepository submissions = mock(AssignmentSubmissionRepository.class);
        SubmissionFileRepository submissionFiles = mock(SubmissionFileRepository.class);
        AssignmentGradeRepository assignmentGrades = mock(AssignmentGradeRepository.class);
        AssignmentGradeRubricScoreRepository gradeRubricScores = mock(AssignmentGradeRubricScoreRepository.class);
        AssignmentRubricCriterionRepository rubricCriteria = mock(AssignmentRubricCriterionRepository.class);
        CourseInstructorRepository courseInstructors = mock(CourseInstructorRepository.class);
        UserRepository users = mock(UserRepository.class);
        UserProfileRepository userProfiles = mock(UserProfileRepository.class);

        TeacherGradingService service = new TeacherGradingService(
                audit, assignments, submissions, submissionFiles, assignmentGrades,
                gradeRubricScores, rubricCriteria, courseInstructors, users, userProfiles, notifications);

        Assignment assignment = new Assignment();
        assignment.setId(UUID.randomUUID());
        assignment.setCourse(course);
        assignment.setTitle("Design Doc");
        assignment.setMaxScore(new BigDecimal("100"));
        assignment.setBlindGrading(true);

        AssignmentSubmission sub = new AssignmentSubmission();
        sub.setId(UUID.randomUUID());
        sub.setAssignment(assignment);
        sub.setEnrollment(enrollment);
        sub.setStatus(AssignmentStatus.SUBMITTED);
        sub.setVersion(3L);

        when(courseInstructors.existsByCourse_IdAndInstructor_Id(course.getId(), instructor1.getId())).thenReturn(true);
        when(assignments.findByCourse_IdOrderByCreatedAtDesc(course.getId())).thenReturn(List.of(assignment));
        when(assignments.findById(assignment.getId())).thenReturn(Optional.of(assignment));
        when(submissions.findByAssignment_IdOrderBySubmittedAtDesc(assignment.getId())).thenReturn(List.of(sub));
        when(submissions.findById(sub.getId())).thenReturn(Optional.of(sub));
        when(submissions.findByIdForUpdate(sub.getId())).thenReturn(Optional.of(sub));
        when(submissions.saveAndFlush(any(AssignmentSubmission.class))).thenAnswer(inv -> inv.getArgument(0));
        when(assignmentGrades.saveAndFlush(any(AssignmentGrade.class))).thenAnswer(inv -> {
            AssignmentGrade g = inv.getArgument(0);
            if (g.getId() == null) g.setId(UUID.randomUUID());
            return g;
        });

        assertThat(service.listAssignmentsForCourse(course.getId(), instructor1.getId())).hasSize(1);
        assertThat(service.listSubmissions(assignment.getId(), instructor1.getId())).hasSize(1);

        // 1. Claim 30m lease + conflict
        UUID lockTok = UUID.randomUUID();
        when(submissions.atomicClaim(eq(sub.getId()), eq(instructor1.getId()), any(), any(), any())).thenAnswer(inv -> {
            sub.setStatus(AssignmentStatus.CLAIMED);
            sub.setClaimedBy(instructor1);
            sub.setClaimedAt(inv.getArgument(2));
            sub.setClaimExpiresAt(inv.getArgument(3));
            sub.setLockToken(lockTok);
            return 1;
        });
        ClaimSubmissionResponse claimed = service.claim(sub.getId(), instructor1.getId(), "INSTRUCTOR");
        assertThat(claimed.lockToken()).isEqualTo(lockTok);

        when(submissions.atomicClaim(eq(sub.getId()), any(), any(), any(), any())).thenReturn(0);
        assertThatThrownBy(() -> service.claim(sub.getId(), instructor1.getId(), "INSTRUCTOR"))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getCode()).isEqualTo(ErrorCode.SUBMISSION_CLAIMED));

        // 2. Heartbeat valid vs missing lockToken
        when(submissions.atomicExtendClaim(eq(sub.getId()), eq(instructor1.getId()), eq(lockTok), any(), any())).thenReturn(1);
        assertThat(service.heartbeat(sub.getId(), instructor1.getId(), "INSTRUCTOR", new LockTokenRequest(lockTok)).lockToken())
                .isEqualTo(lockTok);
        assertThatThrownBy(() -> service.heartbeat(sub.getId(), instructor1.getId(), "INSTRUCTOR", new LockTokenRequest(null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getCode()).isEqualTo(ErrorCode.CLAIM_LOCK_MISMATCH));

        // 3. Grade checks: wrong lockToken -> CLAIM_LOCK_MISMATCH; wrong version -> STALE_VERSION; rubric grading -> GRADED
        assertThatThrownBy(() -> service.grade(sub.getId(), instructor1.getId(), "INSTRUCTOR",
                new GradeSubmissionRequest(new BigDecimal("90"), "Good", 3L, UUID.randomUUID(), null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getCode()).isEqualTo(ErrorCode.CLAIM_LOCK_MISMATCH));

        assertThatThrownBy(() -> service.grade(sub.getId(), instructor1.getId(), "INSTRUCTOR",
                new GradeSubmissionRequest(new BigDecimal("90"), "Good", 99L, lockTok, null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getCode()).isEqualTo(ErrorCode.STALE_VERSION));

        AssignmentRubricCriterion crit = new AssignmentRubricCriterion();
        crit.setId(UUID.randomUUID());
        crit.setAssignment(assignment);
        crit.setTitle("Architecture");
        crit.setMaxPoints(new BigDecimal("50"));
        when(rubricCriteria.findById(crit.getId())).thenReturn(Optional.of(crit));

        SubmissionForGradingResponse graded = service.grade(sub.getId(), instructor1.getId(), "INSTRUCTOR",
                new GradeSubmissionRequest(
                        new BigDecimal("88"),
                        "Solid architecture",
                        3L,
                        lockTok,
                        List.of(new GradeRubricScoreItem(crit.getId(), null, null, new BigDecimal("44"), "Clean", 0))));
        assertThat(graded.status()).isEqualTo(AssignmentStatus.GRADED);
        verify(gradeRubricScores).saveAll(anyList());
        verify(notifications).publish(any());

        // 4. Release active claim by owner
        sub.setStatus(AssignmentStatus.CLAIMED);
        sub.setClaimedBy(instructor1);
        sub.setClaimExpiresAt(Instant.now().plusSeconds(600));
        sub.setLockToken(lockTok);
        SubmissionForGradingResponse released = service.release(sub.getId(), instructor1.getId(), "INSTRUCTOR", new LockTokenRequest(lockTok));
        assertThat(released.status()).isEqualTo(AssignmentStatus.SUBMITTED);
    }

    @Test
    void gradebookServiceAndQuizGradingServiceCoverOfficialGradesWaiversAnalyticsAndEssayGrading() {
        QuizRepository quizzes = mock(QuizRepository.class);
        QuizQuestionRepository quizQuestions = mock(QuizQuestionRepository.class);
        QuizAttemptRepository attempts = mock(QuizAttemptRepository.class);
        QuizResultRepository quizResults = mock(QuizResultRepository.class);
        QuizAnswerRepository quizAnswers = mock(QuizAnswerRepository.class);
        CompletionWaiverRepository waivers = mock(CompletionWaiverRepository.class);
        CourseRepository courses = mock(CourseRepository.class);
        AssignmentRepository assignments = mock(AssignmentRepository.class);
        AssignmentSubmissionRepository submissions = mock(AssignmentSubmissionRepository.class);
        AssignmentGradeRepository grades = mock(AssignmentGradeRepository.class);
        AssignmentGradeRubricScoreRepository gradeRubricScores = mock(AssignmentGradeRubricScoreRepository.class);
        EnrollmentRepository enrollments = mock(EnrollmentRepository.class);
        CourseInstructorRepository courseInstructors = mock(CourseInstructorRepository.class);
        UserProfileRepository userProfiles = mock(UserProfileRepository.class);
        UserRepository users = mock(UserRepository.class);
        QuizAttemptService quizAttemptService = mock(QuizAttemptService.class);

        GradebookService gbService = new GradebookService(
                quizzes, quizQuestions, attempts, quizResults, quizAnswers, waivers,
                courses, assignments, submissions, grades, gradeRubricScores,
                enrollments, courseInstructors, userProfiles);

        Quiz postQuiz = new Quiz();
        postQuiz.setId(UUID.randomUUID());
        postQuiz.setCourse(course);
        postQuiz.setTitle("Final Quiz");
        postQuiz.setQuizType(QuizType.POST_TEST);
        postQuiz.setWeightPercent(new BigDecimal("50"));
        postQuiz.setMaxAttempts(2);

        Quiz preQuiz = new Quiz();
        preQuiz.setId(UUID.randomUUID());
        preQuiz.setCourse(course);
        preQuiz.setTitle("Pre-Test");
        preQuiz.setQuizType(QuizType.PRE_TEST); // excluded from official grade!

        Question qEssay = new Question();
        qEssay.setId(UUID.randomUUID());
        qEssay.setQuestionType(QuestionType.ESSAY);
        qEssay.setQuestionText("Explain Paxos");
        QuizQuestion qq = new QuizQuestion();
        qq.setQuiz(postQuiz);
        qq.setQuestion(qEssay);
        qq.setPoints(new BigDecimal("10"));
        qq.setPosition(0);

        Assignment hw = new Assignment();
        hw.setId(UUID.randomUUID());
        hw.setCourse(course);
        hw.setTitle("HW1");
        hw.setMaxScore(new BigDecimal("100"));
        hw.setWeightPercent(new BigDecimal("50"));

        Assignment waivedHw = new Assignment();
        waivedHw.setId(UUID.randomUUID());
        waivedHw.setCourse(course);
        waivedHw.setTitle("HW2 Waived");
        waivedHw.setMaxScore(new BigDecimal("100"));
        waivedHw.setWeightPercent(new BigDecimal("50"));

        CompletionWaiver cw = new CompletionWaiver();
        cw.setTargetId(waivedHw.getId());

        QuizAttempt qa = new QuizAttempt();
        qa.setId(UUID.randomUUID());
        qa.setQuiz(postQuiz);
        qa.setEnrollment(enrollment);
        qa.setAttemptNumber(1);
        qa.setStartedAt(Instant.now().minusSeconds(120));
        qa.setSubmittedAt(Instant.now().minusSeconds(60));
        qa.setStatus(QuizAttemptStatus.SUBMITTED);
        QuizResult qr = new QuizResult();
        qr.setAttempt(qa);
        qr.setAutoScore(new BigDecimal("8.00"));
        qr.setFinalScore(new BigDecimal("8.00")); // 80%

        AssignmentSubmission hwSub = new AssignmentSubmission();
        hwSub.setId(UUID.randomUUID());
        hwSub.setAssignment(hw);
        hwSub.setEnrollment(enrollment);
        hwSub.setStatus(AssignmentStatus.GRADED);
        AssignmentGrade hwGrade = new AssignmentGrade();
        hwGrade.setScore(new BigDecimal("90.00")); // 90%

        when(courses.findById(course.getId())).thenReturn(Optional.of(course));
        when(courseInstructors.existsByCourse_IdAndInstructor_Id(course.getId(), instructor1.getId())).thenReturn(true);
        when(quizzes.findByCourse_IdOrderByCreatedAtDesc(course.getId())).thenReturn(List.of(postQuiz, preQuiz));
        when(quizzes.findById(postQuiz.getId())).thenReturn(Optional.of(postQuiz));
        when(quizQuestions.findByQuiz_IdOrderByPositionAsc(postQuiz.getId())).thenReturn(List.of(qq));
        when(quizQuestions.findByQuiz_IdOrderByPositionAsc(preQuiz.getId())).thenReturn(List.of());
        when(assignments.findByCourse_IdOrderByCreatedAtDesc(course.getId())).thenReturn(List.of(hw, waivedHw));
        when(enrollments.findByCourse_IdAndStatusIn(eq(course.getId()), anySet())).thenReturn(List.of(enrollment));
        when(waivers.findByEnrollment_Id(enrollment.getId())).thenReturn(List.of(cw));
        when(attempts.findByQuiz_IdAndEnrollment_IdOrderByAttemptNumberAsc(postQuiz.getId(), enrollment.getId())).thenReturn(List.of(qa));
        when(attempts.findByQuiz_IdAndEnrollment_IdOrderByAttemptNumberAsc(preQuiz.getId(), enrollment.getId())).thenReturn(List.of());
        when(quizResults.findByAttempt_Id(qa.getId())).thenReturn(Optional.of(qr));
        when(submissions.findByAssignment_IdAndEnrollment_Id(hw.getId(), enrollment.getId())).thenReturn(Optional.of(hwSub));
        when(grades.findBySubmission_Id(hwSub.getId())).thenReturn(Optional.of(hwGrade));

        GradebookResponse gb = gbService.gradebook(course.getId(), instructor1.getId(), "INSTRUCTOR");
        assertThat(gb.rows()).hasSize(1);
        assertThat(gb.rows().getFirst().finalPercent()).isEqualTo(85.0); // (80*50 + 90*50)/100 = 85.0 (waivedHw omitted!)
        assertThat(gb.rows().getFirst().passed()).isTrue();

        // pendingGrading + quizAnalytics
        hwSub.setStatus(AssignmentStatus.SUBMITTED);
        when(submissions.findByStatusInOrderBySubmittedAtAsc(anySet())).thenReturn(List.of(hwSub));
        assertThat(gbService.pendingGrading(rootAdmin.getId(), "ADMIN")).hasSize(1);

        QuizAnswer essayAns = new QuizAnswer();
        essayAns.setId(UUID.randomUUID());
        essayAns.setAttempt(qa);
        essayAns.setQuestion(qEssay);
        essayAns.setCorrect(true);
        when(attempts.findByQuiz_IdOrderByStartedAtDesc(postQuiz.getId())).thenReturn(List.of(qa));
        when(quizAnswers.findByAttempt_Id(qa.getId())).thenReturn(List.of(essayAns));
        QuizAnalyticsResponse analytics = gbService.quizAnalytics(course.getId(), postQuiz.getId(), instructor1.getId(), "INSTRUCTOR");
        assertThat(analytics.attemptCount()).isEqualTo(1);
        assertThat(analytics.averageScore()).isEqualByComparingTo("8.00");

        // QuizGradingService: pendingEssays, gradeEssay, adjustScore
        QuizGradingService qgService = new QuizGradingService(
                audit, quizAnswers, attempts, quizResults, quizQuestions,
                courseInstructors, users, userProfiles, quizAttemptService, notifications);
        when(quizAnswers.findPendingEssays()).thenReturn(List.of(essayAns));
        when(quizAnswers.findById(essayAns.getId())).thenReturn(Optional.of(essayAns));
        when(attempts.findByIdForUpdate(qa.getId())).thenReturn(Optional.of(qa));
        when(ReflectionTestUtils.invokeMethod(quizAttemptService, "recomputeScore", qa, List.of(qq)))
                .thenReturn(new BigDecimal("9.50"));

        assertThat(qgService.pendingEssays(instructor1.getId(), "INSTRUCTOR")).hasSize(1);

        qgService.gradeEssay(essayAns.getId(), instructor1.getId(), "INSTRUCTOR",
                new QuizGradingDtos.GradeEssayRequest(new BigDecimal("9.50"), "Excellent Paxos breakdown"));
        assertThat(essayAns.getAwardedScore()).isEqualByComparingTo("9.50");
        verify(notifications).send(eq(student.getId()), eq("QUIZ_GRADED"), anyString(), anyString(), anyString(), eq(course.getId()));

        qgService.adjustScore(qa.getId(), instructor1.getId(), "INSTRUCTOR",
                new QuizGradingDtos.AdjustScoreRequest(new BigDecimal("10.00"), "Bonus insight"));
        assertThat(qr.getFinalScore()).isEqualByComparingTo("10.00");

        // Pure MCQ quiz cannot be manually score-adjusted
        Question mcq = new Question();
        mcq.setId(UUID.randomUUID());
        mcq.setQuestionType(QuestionType.SINGLE_CHOICE);
        QuizQuestion mcqQq = new QuizQuestion();
        mcqQq.setQuiz(preQuiz);
        mcqQq.setQuestion(mcq);
        mcqQq.setPoints(BigDecimal.TEN);
        QuizAttempt mcqAttempt = new QuizAttempt();
        mcqAttempt.setId(UUID.randomUUID());
        mcqAttempt.setQuiz(preQuiz);
        when(attempts.findByIdForUpdate(mcqAttempt.getId())).thenReturn(Optional.of(mcqAttempt));
        when(quizQuestions.findByQuiz_IdOrderByPositionAsc(preQuiz.getId())).thenReturn(List.of(mcqQq));

        assertThatThrownBy(() -> qgService.adjustScore(mcqAttempt.getId(), instructor1.getId(), "INSTRUCTOR",
                new QuizGradingDtos.AdjustScoreRequest(new BigDecimal("5.00"), "Try override")))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getCode()).isEqualTo(ErrorCode.FORBIDDEN));
    }
}
