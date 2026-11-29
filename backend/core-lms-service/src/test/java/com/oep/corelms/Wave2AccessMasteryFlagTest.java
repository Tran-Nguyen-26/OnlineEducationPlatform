package com.oep.corelms;

import com.oep.corelms.config.MinioBucketInitializer;
import com.oep.corelms.controller.AdminContentFlagController;
import com.oep.corelms.controller.AdminInviteCodeController;
import com.oep.corelms.controller.EnrollmentController;
import com.oep.corelms.controller.HlsController;
import com.oep.corelms.controller.LessonNoteController;
import com.oep.corelms.controller.StudentContentController;
import com.oep.corelms.controller.TeacherContentFlagController;
import com.oep.corelms.dto.admin.BatchInviteCodeRequest;
import com.oep.corelms.dto.admin.LessonCompletionRuleRequest;
import com.oep.corelms.dto.admin.RevokeInviteCodeRequest;
import com.oep.corelms.dto.flag.CreateContentFlagRequest;
import com.oep.corelms.dto.flag.ResolveContentFlagRequest;
import com.oep.corelms.dto.student.CourseOutlineResponse;
import com.oep.corelms.dto.student.ExtendEnrollmentRequest;
import com.oep.corelms.repository.*;
import com.oep.corelms.scheduler.EnrollmentAccessExpiryScheduler;
import com.oep.corelms.service.*;
import com.oep.corelms.service.StreamHeartbeatService.HeartbeatRequest;
import com.oep.coremodel.entity.assignment.Assignment;
import com.oep.coremodel.entity.assignment.AssignmentGrade;
import com.oep.coremodel.entity.assignment.AssignmentRubricCriterion;
import com.oep.coremodel.entity.assignment.AssignmentSubmission;
import com.oep.coremodel.entity.course.*;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.enrollment.LessonProgress;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.identity.UserProfile;
import com.oep.coremodel.entity.quiz.*;
import com.oep.coremodel.entity.registration.CourseInviteCode;
import com.oep.coremodel.enums.*;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "oep.storage.endpoint=http://localhost:9000",
        "oep.storage.access-key=oep",
        "oep.storage.secret-key=oep_secret",
        "oep.storage.bucket=oep-content",
        "spring.rabbitmq.listener.simple.auto-startup=false",
        "oep.ai-tutor.enabled=true",
        "oep.ai-tutor.base-url=http://localhost:8000",
        "oep.ai-tutor.service-jwt-secret=test-ai-tutor-secret-key-minimum-32-bytes-long"
})
@Testcontainers(disabledWithoutDocker = true)
class Wave2AccessMasteryFlagTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.14");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @MockBean
    private MinioBucketInitializer minioBucketInitializer;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        registry.add("oep.datasource.primary.jdbc-url", POSTGRES::getJdbcUrl);
        registry.add("oep.datasource.primary.username", POSTGRES::getUsername);
        registry.add("oep.datasource.primary.password", POSTGRES::getPassword);
        registry.add("oep.datasource.replica.jdbc-url", POSTGRES::getJdbcUrl);
        registry.add("oep.datasource.replica.username", POSTGRES::getUsername);
        registry.add("oep.datasource.replica.password", POSTGRES::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @Autowired AdminInviteCodeController inviteCodeController;
    @Autowired AdminInviteCodeService inviteCodeService;
    @Autowired EnrollmentController enrollmentController;
    @Autowired EnrollmentService enrollmentService;
    @Autowired EnrollmentAccessExpiryScheduler expiryScheduler;
    @Autowired StudentCourseService studentCourseService;
    @Autowired StudentCourseContentService contentService;
    @Autowired StudentContentController studentContentController;
    @Autowired StreamHeartbeatService streamHeartbeat;
    @Autowired HlsController hlsController;
    @Autowired CourseMessageService messageService;
    @Autowired AnnouncementService announcementService;
    @Autowired LessonNoteController noteController;
    @Autowired AiTutorAccessPolicy aiTutorAccessPolicy;
    @Autowired AdminLessonCompletionRuleService completionRuleService;
    @Autowired LessonAccessService lessonAccessService;
    @Autowired FastTrackEvaluationService fastTrackService;
    @Autowired FinalGradeService finalGradeService;
    @Autowired CourseCompletionService courseCompletionService;
    @Autowired TeacherContentFlagController teacherFlagController;
    @Autowired AdminContentFlagController adminFlagController;

    @Autowired UserRepository users;
    @Autowired UserProfileRepository profiles;
    @Autowired SubjectRepository subjects;
    @Autowired CourseRepository courses;
    @Autowired CourseModuleRepository modules;
    @Autowired LessonRepository lessons;
    @Autowired LessonContentRepository lessonContents;
    @Autowired CourseInviteCodeRepository inviteCodes;
    @Autowired EnrollmentRepository enrollments;
    @Autowired LessonProgressRepository lessonProgress;
    @Autowired CourseInstructorRepository courseInstructors;
    @Autowired QuizRepository quizzes;
    @Autowired QuestionRepository questions;
    @Autowired QuizQuestionRepository quizQuestions;
    @Autowired QuizAttemptRepository quizAttempts;
    @Autowired QuizAnswerRepository quizAnswers;
    @Autowired QuizResultRepository quizResults;
    @Autowired AssignmentRepository assignments;
    @Autowired AssignmentSubmissionRepository submissions;
    @Autowired AssignmentGradeRepository assignmentGrades;
    @Autowired OutboxEventRepository outboxEvents;
    @Autowired StringRedisTemplate redis;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;
    @Autowired PlatformTransactionManager txManager;

    private static Jwt jwtFor(User u) {
        return Jwt.withTokenValue("test-token")
                .header("alg", "none")
                .subject(u.getId().toString())
                .claim("role", u.getRole().name())
                .build();
    }

    private User mkUser(String prefix, UserRole role) {
        User u = new User();
        u.setEmail(prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@w2.local");
        u.setRole(role);
        u.setAccountStatus(AccountStatus.ACTIVE);
        u.setEmailVerifiedAt(Instant.now());
        u = users.save(u);
        UserProfile p = new UserProfile();
        p.setUser(u);
        p.setFullName(prefix);
        profiles.save(p);
        return u;
    }

    private Course mkCourse(User admin, Integer accessPeriodDays, LearningMode mode) {
        Subject sub = new Subject();
        sub.setName("Sub-" + UUID.randomUUID().toString().substring(0, 8));
        sub = subjects.save(sub);
        Course c = new Course();
        c.setSubject(sub);
        c.setTitle("Wave2 Course " + UUID.randomUUID().toString().substring(0, 6));
        c.setCreatedBy(admin);
        c.setLifecycleStatus(CourseLifecycleStatus.PUBLISHED);
        c.setLearningMode(mode);
        c.setAccessPeriodDays(accessPeriodDays);
        c.setPassingPercent(50);
        return courses.save(c);
    }

    private Enrollment mkEnrollment(Course c, User student, User admin, EnrollmentStatus status) {
        CourseInviteCode ic = new CourseInviteCode();
        ic.setCourse(c);
        ic.setCode("IC-" + UUID.randomUUID().toString().substring(0, 6));
        ic.setCreatedBy(admin);
        ic = inviteCodes.save(ic);
        Enrollment en = new Enrollment();
        en.setCourse(c);
        en.setStudent(student);
        en.setInviteCode(ic);
        en.setStatus(status);
        return en;
    }

    @Test
    void inviteCodeBatchCsvRevokeReissueAndExtensionLifecycle() {
        record Fixture(User admin, User student, User completedStudent, Course course) {}
        Fixture f = new TransactionTemplate(txManager).execute(s -> {
            User admin = mkUser("adm-inv", UserRole.ADMIN);
            User student = mkUser("stu-inv", UserRole.STUDENT);
            User completedStudent = mkUser("stu-comp", UserRole.STUDENT);
            Course course = mkCourse(admin, 7, LearningMode.SEQUENTIAL);
            Enrollment completed = mkEnrollment(course, completedStudent, admin, EnrollmentStatus.COMPLETED);
            completed.setCompletedAt(Instant.now().minus(1, ChronoUnit.DAYS));
            completed.setAccessExpiresAt(Instant.now().minus(1, ChronoUnit.HOURS));
            enrollments.save(completed);
            return new Fixture(admin, student, completedStudent, course);
        });

        Jwt adminJwt = jwtFor(f.admin());
        Jwt studentJwt = jwtFor(f.student());

        // Validation: EXTENSION requires extensionDays > 0
        assertThrows(BusinessException.class, () -> inviteCodeController.batchGenerate(
                adminJwt, f.course().getId(), new BatchInviteCodeRequest(2, InviteCodeType.EXTENSION, null, 1, 0)));

        var batch = inviteCodeController.batchGenerate(
                adminJwt, f.course().getId(),
                new BatchInviteCodeRequest(3, InviteCodeType.EXTENSION, Instant.now().plus(30, ChronoUnit.DAYS), 2, 14));
        assertEquals(3, batch.count());
        assertEquals(InviteCodeType.EXTENSION, batch.codeType());

        String csv = new String(inviteCodeController.exportCsv(f.course().getId()).getBody(), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(csv.startsWith("\uFEFF"));
        assertTrue(csv.contains("code,codeType,maxUses,usedCount,expiresAt,active,extensionDays,enrollUrl"));
        assertTrue(csv.contains("/student/explore?courseId=" + f.course().getId() + "&code=" + batch.codes().getFirst().code()));

        // Create enrollment code, use twice, revoke, reissue -> remaining 3
        var enrollCode = inviteCodeService.generate(f.course().getId(), Instant.now().plus(10, ChronoUnit.DAYS), 5, f.admin().getId());
        CourseInviteCode codeEntity = inviteCodes.findById(enrollCode.id()).orElseThrow();
        codeEntity.setUsedCount(2);
        inviteCodes.saveAndFlush(codeEntity);

        var revoked = inviteCodeController.revoke(adminJwt, f.course().getId(), enrollCode.id(), new RevokeInviteCodeRequest("Leaked"));
        assertFalse(revoked.active());
        assertNotNull(revoked.revokedAt());
        assertEquals("Leaked", revoked.revokedReason());

        var reissued = inviteCodeController.reissue(adminJwt, f.course().getId(), enrollCode.id());
        assertEquals(enrollCode.id(), reissued.reissuedFromId());
        assertEquals(3, reissued.maxUses());
        assertTrue(reissued.active());

        // Exhausted code reissue gets maxUses = 1
        var exhaustedCode = inviteCodeService.generate(f.course().getId(), null, 1, f.admin().getId());
        CourseInviteCode exEntity = inviteCodes.findById(exhaustedCode.id()).orElseThrow();
        exEntity.setUsedCount(1);
        inviteCodes.saveAndFlush(exEntity);
        var reissuedExhausted = inviteCodeController.reissue(adminJwt, f.course().getId(), exhaustedCode.id());
        assertEquals(1, reissuedExhausted.maxUses());

        // Cannot enroll with EXTENSION code
        String extCodeStr = batch.codes().getFirst().code();
        BusinessException wrongType = assertThrows(BusinessException.class,
                () -> enrollmentService.enroll(f.course().getId(), f.student().getId(), extCodeStr));
        assertEquals(ErrorCode.INVALID_INVITE_CODE, wrongType.getCode());

        // Enroll with ENROLLMENT code -> accessExpiresAt computed (~7 days)
        var enrolled = enrollmentService.enroll(f.course().getId(), f.student().getId(), reissued.code());
        assertEquals(EnrollmentStatus.ACTIVE, enrolled.status());
        assertNotNull(enrolled.accessExpiresAt());

        // Expire access and run scheduler sweep -> transitions ACTIVE to ARCHIVED_STATIC, never overwrites COMPLETED
        new TransactionTemplate(txManager).executeWithoutResult(s -> {
            Enrollment e = enrollments.findById(enrolled.enrollmentId()).orElseThrow();
            e.setAccessExpiresAt(Instant.now().minus(5, ChronoUnit.MINUTES));
            enrollments.save(e);
        });
        expiryScheduler.sweep();

        Enrollment afterSweep = enrollments.findById(enrolled.enrollmentId()).orElseThrow();
        assertEquals(EnrollmentStatus.ARCHIVED_STATIC, afterSweep.getStatus());
        assertNotNull(afterSweep.getArchivedAt());
        Enrollment completedAfter = enrollments.findByCourseIdAndStudentId(f.course().getId(), f.completedStudent().getId()).orElseThrow();
        assertEquals(EnrollmentStatus.COMPLETED, completedAfter.getStatus());

        // Re-enrolling while ARCHIVED_STATIC throws ALREADY_ENROLLED
        BusinessException alreadyEx = assertThrows(BusinessException.class,
                () -> enrollmentService.enroll(f.course().getId(), f.student().getId(), reissued.code()));
        assertEquals(ErrorCode.ALREADY_ENROLLED, alreadyEx.getCode());

        // Extend using EXTENSION code -> reactivates ARCHIVED_STATIC -> ACTIVE and adds 14 days
        var extended = enrollmentController.extend(studentJwt, enrolled.enrollmentId(), new ExtendEnrollmentRequest(extCodeStr));
        assertEquals(EnrollmentStatus.ACTIVE, extended.status());
        assertNull(extended.archivedAt());
        assertFalse(extended.effectivelyArchived());
        assertTrue(extended.accessExpiresAt().isAfter(Instant.now().plus(13, ChronoUnit.DAYS)));

        Integer extendAudit = jdbc.queryForObject(
                "select count(*) from audit_logs where actor_id = ? and action = 'EXTEND_ENROLLMENT'",
                Integer.class, f.student().getId());
        assertEquals(1, extendAudit);
    }

    @Test
    void archivedStaticReadOnlyAnd15hFairUseQuota() {
        record Fixture(User admin, User student, Course course, Lesson lesson, LessonContent video, LessonContent text) {}
        Fixture f = new TransactionTemplate(txManager).execute(s -> {
            User admin = mkUser("adm-arch", UserRole.ADMIN);
            User student = mkUser("stu-arch", UserRole.STUDENT);
            Course course = mkCourse(admin, 30, LearningMode.FREE_NAVIGATION);
            CourseModule m = new CourseModule();
            m.setCourse(course);
            m.setTitle("M1");
            m.setPosition(0);
            em.persist(m);
            Lesson l = new Lesson();
            l.setModule(m);
            l.setTitle("L1");
            l.setPosition(0);
            l = lessons.save(l);

            LessonContent video = new LessonContent();
            video.setLesson(l);
            video.setContentType(ContentType.VIDEO);
            video.setTitle("Video 1");
            video.setObjectKey("lesson-contents/v1.mp4");
            video.setDurationSeconds(120);
            video.setUploadStatus(UploadStatus.AVAILABLE);
            video.setTranscodeStatus(TranscodeStatus.READY);
            video.setHlsPrefix("hls/" + UUID.randomUUID());
            video = lessonContents.save(video);

            LessonContent text = new LessonContent();
            text.setLesson(l);
            text.setContentType(ContentType.TEXT);
            text.setTitle("Doc 1");
            text.setTextContent("Hello");
            text.setUploadStatus(UploadStatus.AVAILABLE);
            text = lessonContents.save(text);

            Enrollment en = mkEnrollment(course, student, admin, EnrollmentStatus.ARCHIVED_STATIC);
            en.setArchivedAt(Instant.now().minus(1, ChronoUnit.DAYS));
            en.setAccessExpiresAt(Instant.now().minus(1, ChronoUnit.DAYS));
            enrollments.save(en);
            return new Fixture(admin, student, course, l, video, text);
        });

        Jwt stuJwt = jwtFor(f.student());
        var catalog = studentCourseService.listCatalog(f.student().getId());
        var courseCard = catalog.stream().filter(c -> c.id().equals(f.course().getId())).findFirst().orElseThrow();
        assertTrue(courseCard.archivedStatic());
        assertFalse(courseCard.enrolled());

        CourseOutlineResponse outline = contentService.getOutline(f.course().getId(), f.student().getId());
        assertTrue(outline.readOnly());
        assertTrue(outline.effectivelyArchived());
        assertEquals(54000L, outline.archivedMonthlyLimitSeconds());

        // Read-only allowed
        assertNotNull(messageService.list(f.course().getId(), f.student().getId(), "STUDENT", null));
        assertNotNull(announcementService.list(f.course().getId(), f.student().getId(), "STUDENT"));
        assertNotNull(noteController.get(stuJwt, f.lesson().getId()));
        assertEquals(f.text().getId(), contentService.authorizeContent(f.text().getId(), f.student().getId(), "STUDENT").getId());

        // Writes blocked with ACCESS_EXPIRED
        assertEquals(ErrorCode.ACCESS_EXPIRED, assertThrows(BusinessException.class,
                () -> messageService.post(f.course().getId(), f.student().getId(), "STUDENT", "hi", f.lesson().getId())).getCode());
        assertEquals(ErrorCode.ACCESS_EXPIRED, assertThrows(BusinessException.class,
                () -> noteController.save(stuJwt, f.lesson().getId(), new LessonNoteController.SaveNoteRequest("note"))).getCode());
        assertEquals(ErrorCode.ACCESS_EXPIRED, assertThrows(BusinessException.class,
                () -> contentService.updateLessonProgress(f.lesson().getId(), f.student().getId(), LessonProgressStatus.COMPLETED)).getCode());
        assertEquals(ErrorCode.ACCESS_EXPIRED, assertThrows(BusinessException.class,
                () -> courseCompletionService.complete(f.course().getId(), f.student().getId())).getCode());
        assertEquals(ErrorCode.ACCESS_EXPIRED, assertThrows(BusinessException.class,
                () -> aiTutorAccessPolicy.requireCourseAccess(f.student().getId(), "STUDENT", f.course().getId())).getCode());

        // Fair-use quota warning at >= 43200s and block at >= 54000s
        String fairUseKey = StudentCourseContentService.archivedWatchKey(f.student().getId(), Instant.now());
        redis.opsForValue().set(fairUseKey, "43195");
        var hbWarn = streamHeartbeat.recordHeartbeat(f.student().getId(), "STUDENT",
                new HeartbeatRequest(f.lesson().getId(), f.video().getId(), "dev-a", "sess-a", 10, 10, true), "dev-a");
        assertTrue(hbWarn.archivedQuotaWarning());
        assertEquals(43205L, hbWarn.archivedMonthlyWatchedSeconds());
        assertEquals(54000L, hbWarn.archivedMonthlyLimitSeconds());

        redis.opsForValue().set(fairUseKey, "54000");
        assertEquals(ErrorCode.ARCHIVED_FAIR_USE_EXCEEDED, assertThrows(BusinessException.class,
                () -> contentService.authorizeContent(f.video().getId(), f.student().getId(), "STUDENT")).getCode());
        assertEquals(ErrorCode.ARCHIVED_FAIR_USE_EXCEEDED, assertThrows(BusinessException.class,
                () -> hlsController.master(stuJwt, f.video().getId(), "sess-a")).getCode());
        assertEquals(ErrorCode.ARCHIVED_FAIR_USE_EXCEEDED, assertThrows(BusinessException.class,
                () -> streamHeartbeat.recordHeartbeat(f.student().getId(), "STUDENT",
                        new HeartbeatRequest(f.lesson().getId(), f.video().getId(), "dev-a", "sess-a", 20, 10, false), "dev-a")).getCode());
        // TEXT remains readable even after video fair-use quota is exhausted
        assertEquals(f.text().getId(), contentService.authorizeContent(f.text().getId(), f.student().getId(), "STUDENT").getId());
    }

    @Test
    void tamperProofHeartbeatBucketsAndYoutubeOnlyReportVideoProgress() {
        record Fixture(User student, Lesson videoLesson, LessonContent video, Lesson ytLesson, Enrollment enrollment) {}
        Fixture f = new TransactionTemplate(txManager).execute(s -> {
            User admin = mkUser("adm-hb", UserRole.ADMIN);
            User student = mkUser("stu-hb", UserRole.STUDENT);
            Course course = mkCourse(admin, null, LearningMode.FREE_NAVIGATION);
            CourseModule m = new CourseModule();
            m.setCourse(course); m.setTitle("M"); m.setPosition(0);
            em.persist(m);

            Lesson videoLesson = new Lesson();
            videoLesson.setModule(m); videoLesson.setTitle("VideoL"); videoLesson.setPosition(0);
            videoLesson = lessons.save(videoLesson);
            LessonContent video = new LessonContent();
            video.setLesson(videoLesson); video.setContentType(ContentType.VIDEO); video.setTitle("Vid");
            video.setDurationSeconds(100); video.setUploadStatus(UploadStatus.AVAILABLE);
            video = lessonContents.save(video);

            Lesson ytLesson = new Lesson();
            ytLesson.setModule(m); ytLesson.setTitle("YT"); ytLesson.setPosition(1);
            ytLesson = lessons.save(ytLesson);
            LessonContent yt = new LessonContent();
            yt.setLesson(ytLesson); yt.setContentType(ContentType.LINK); yt.setTitle("YT");
            yt.setExternalUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ");
            yt.setUploadStatus(UploadStatus.AVAILABLE);
            lessonContents.save(yt);

            Enrollment en = mkEnrollment(course, student, admin, EnrollmentStatus.ACTIVE);
            en = enrollments.save(en);
            return new Fixture(student, videoLesson, video, ytLesson, en);
        });

        // Spoofed client % rejected for uploaded VIDEO lesson
        assertEquals(ErrorCode.VALIDATION_FAILED, assertThrows(BusinessException.class,
                () -> contentService.reportVideoProgress(f.videoLesson().getId(), f.student().getId(), 99)).getCode());

        // Heartbeat 1: pos=0, delta=10 -> bucket 0 -> 10%
        streamHeartbeat.recordHeartbeat(f.student().getId(), "STUDENT",
                new HeartbeatRequest(f.videoLesson().getId(), f.video().getId(), "d1", "s1", 0, 10, true), "d1");
        // Heartbeat 2 immediately after: client claims delta=45 at pos=25 -> capped at 0+5=5s, bucket 2 -> 20%
        streamHeartbeat.recordHeartbeat(f.student().getId(), "STUDENT",
                new HeartbeatRequest(f.videoLesson().getId(), f.video().getId(), "d1", "s1", 25, 45, false), "d1");

        LessonProgress lp = lessonProgress.findByEnrollmentIdAndLessonId(f.enrollment().getId(), f.videoLesson().getId()).orElseThrow();
        assertEquals(15, lp.getWatchedSeconds());
        assertEquals("0,2", lp.getWatchedBuckets());
        assertEquals(20, lp.getWatchedPercent());

        // YouTube LINK lesson allows reportVideoProgress
        studentContentController.videoProgress(jwtFor(f.student()), f.ytLesson().getId(),
                new StudentContentController.VideoProgressRequest(85));
        LessonProgress ytLp = lessonProgress.findByEnrollmentIdAndLessonId(f.enrollment().getId(), f.ytLesson().getId()).orElseThrow();
        assertEquals(85, ytLp.getWatchedPercent());
    }

    @Test
    void sequentialMasteryDocReadFastTrackAndWeightedOfficialGrade() {
        record Fixture(User student, Course course, Lesson l1, Lesson l2, Lesson l3, Enrollment enrollment) {}
        Fixture f = new TransactionTemplate(txManager).execute(s -> {
            User admin = mkUser("adm-ft", UserRole.ADMIN);
            User student = mkUser("stu-ft", UserRole.STUDENT);
            Course course = mkCourse(admin, null, LearningMode.SEQUENTIAL);

            LearningOutcome lo1 = new LearningOutcome();
            lo1.setCourse(course); lo1.setCode("LO1"); lo1.setTitle("LO 1"); lo1.setBloomLevel(BloomLevel.REMEMBER);
            em.persist(lo1);
            LearningOutcome lo2 = new LearningOutcome();
            lo2.setCourse(course); lo2.setCode("LO2"); lo2.setTitle("LO 2"); lo2.setBloomLevel(BloomLevel.APPLY);
            em.persist(lo2);

            CourseModule m = new CourseModule();
            m.setCourse(course); m.setTitle("M1"); m.setPosition(0);
            em.persist(m);

            Lesson l1 = new Lesson(); l1.setModule(m); l1.setTitle("L1"); l1.setPosition(0); l1.setRequired(true); l1.setLearningOutcome(lo1);
            l1 = lessons.save(l1);
            Lesson l2 = new Lesson(); l2.setModule(m); l2.setTitle("L2"); l2.setPosition(1); l2.setRequired(true); l2.setLearningOutcome(lo2);
            l2 = lessons.save(l2);
            Lesson l3 = new Lesson(); l3.setModule(m); l3.setTitle("L3"); l3.setPosition(2); l3.setRequired(true); l3.setLearningOutcome(lo1);
            l3 = lessons.save(l3);

            LessonContent v1 = new LessonContent();
            v1.setLesson(l1); v1.setContentType(ContentType.VIDEO); v1.setTitle("V1");
            v1.setDurationSeconds(100); v1.setUploadStatus(UploadStatus.AVAILABLE);
            lessonContents.save(v1);

            Enrollment en = mkEnrollment(course, student, admin, EnrollmentStatus.ACTIVE);
            en = enrollments.save(en);

            // PRE_TEST with Q1 (LO1, 10/10 = 100%) and Q2 (LO2, 0/10 = 0%)
            Quiz preTest = new Quiz();
            preTest.setCourse(course); preTest.setLesson(l2); preTest.setCreatedBy(admin);
            preTest.setTitle("PreTest"); preTest.setQuizType(QuizType.PRE_TEST);
            preTest = quizzes.save(preTest);

            Question q1 = new Question(); q1.setQuestionType(QuestionType.SINGLE_CHOICE); q1.setQuestionText("Q1"); q1.setLearningOutcome(lo1);
            q1 = questions.save(q1);
            Question q2 = new Question(); q2.setQuestionType(QuestionType.SINGLE_CHOICE); q2.setQuestionText("Q2"); q2.setLearningOutcome(lo2);
            q2 = questions.save(q2);

            QuizQuestion qq1 = new QuizQuestion(); qq1.setId(new QuizQuestionId(preTest.getId(), q1.getId()));
            qq1.setQuiz(preTest); qq1.setQuestion(q1); qq1.setPoints(BigDecimal.TEN); quizQuestions.save(qq1);
            QuizQuestion qq2 = new QuizQuestion(); qq2.setId(new QuizQuestionId(preTest.getId(), q2.getId()));
            qq2.setQuiz(preTest); qq2.setQuestion(q2); qq2.setPoints(BigDecimal.TEN); quizQuestions.save(qq2);

            QuizAttempt att = new QuizAttempt();
            att.setQuiz(preTest); att.setEnrollment(en); att.setAttemptNumber(1);
            att.setStatus(QuizAttemptStatus.SUBMITTED); att.setSubmittedAt(Instant.now());
            att = quizAttempts.save(att);

            QuizAnswer a1 = new QuizAnswer(); a1.setAttempt(att); a1.setQuestion(q1); a1.setCorrect(true); a1.setAwardedScore(BigDecimal.TEN);
            quizAnswers.save(a1);
            QuizAnswer a2 = new QuizAnswer(); a2.setAttempt(att); a2.setQuestion(q2); a2.setCorrect(false); a2.setAwardedScore(BigDecimal.ZERO);
            quizAnswers.save(a2);

            QuizResult qr = new QuizResult(); qr.setAttempt(att); qr.setAutoScore(BigDecimal.TEN); qr.setFinalScore(BigDecimal.TEN);
            quizResults.save(qr);

            // Official POST_TEST (weight 60%, score 80%) and Assignment (weight 40%, score 50%) -> 68%
            Quiz postTest = new Quiz();
            postTest.setCourse(course); postTest.setCreatedBy(admin);
            postTest.setTitle("PostTest"); postTest.setQuizType(QuizType.POST_TEST); postTest.setWeightPercent(new BigDecimal("60.00"));
            postTest = quizzes.save(postTest);
            Question qPost = new Question(); qPost.setQuestionType(QuestionType.SINGLE_CHOICE); qPost.setQuestionText("QP");
            qPost = questions.save(qPost);
            QuizQuestion qqPost = new QuizQuestion(); qqPost.setId(new QuizQuestionId(postTest.getId(), qPost.getId()));
            qqPost.setQuiz(postTest); qqPost.setQuestion(qPost); qqPost.setPoints(BigDecimal.TEN); quizQuestions.save(qqPost);
            QuizAttempt postAtt = new QuizAttempt();
            postAtt.setQuiz(postTest); postAtt.setEnrollment(en); postAtt.setAttemptNumber(1);
            postAtt.setStatus(QuizAttemptStatus.SUBMITTED); postAtt.setSubmittedAt(Instant.now());
            postAtt = quizAttempts.save(postAtt);
            QuizResult postRes = new QuizResult(); postRes.setAttempt(postAtt);
            postRes.setAutoScore(new BigDecimal("8.00")); postRes.setFinalScore(new BigDecimal("8.00"));
            quizResults.save(postRes);

            Assignment asn = new Assignment();
            asn.setCourse(course); asn.setCreatedBy(admin); asn.setTitle("Essay");
            asn.setMaxScore(new BigDecimal("100.00")); asn.setWeightPercent(new BigDecimal("40.00"));
            asn = assignments.save(asn);
            AssignmentSubmission sub = new AssignmentSubmission();
            sub.setAssignment(asn); sub.setEnrollment(en); sub.setStatus(AssignmentStatus.GRADED); sub.setSubmittedAt(Instant.now());
            sub = submissions.save(sub);
            AssignmentGrade gr = new AssignmentGrade();
            gr.setSubmission(sub); gr.setScore(new BigDecimal("50.00")); gr.setGradedBy(admin);
            assignmentGrades.save(gr);

            return new Fixture(student, course, l1, l2, l3, en);
        });

        // FastTrack exempts L1 and L3 (LO1=100%), not L2 (LO2=0%). Sequential allows L1, L2, AND L3!
        List<UUID> readable = lessonAccessService.readableLessonIds(f.enrollment());
        assertTrue(readable.containsAll(List.of(f.l1().getId(), f.l2().getId(), f.l3().getId())));

        // Completion rules: L1 has minVideoPercentage=80 (bypassed via fast-track!), L2 has requireDocRead=true + requireQuiz=true (PRE_TEST excluded)
        completionRuleService.upsert(f.l1().getId(), new LessonCompletionRuleRequest(0, new BigDecimal("80.00"), false, false, false));
        var ruleL2 = completionRuleService.upsert(f.l2().getId(), new LessonCompletionRuleRequest(0, BigDecimal.ZERO, true, false, true));
        assertTrue(ruleL2.requireDocRead());

        // L1 completes even with 0% watched video because it is fast-tracked, and marks LessonProgress.fastTracked = true
        contentService.updateLessonProgress(f.l1().getId(), f.student().getId(), LessonProgressStatus.COMPLETED);
        LessonProgress l1Progress = lessonProgress.findByEnrollmentIdAndLessonId(f.enrollment().getId(), f.l1().getId()).orElseThrow();
        assertTrue(l1Progress.isFastTracked());
        assertNotNull(l1Progress.getFastTrackSourceQuizId());

        // L2 blocked by requireDocRead until markDocRead is called; PRE_TEST on L2 is ignored by requireQuiz
        assertEquals(ErrorCode.COMPLETION_RULE_NOT_MET, assertThrows(BusinessException.class,
                () -> contentService.updateLessonProgress(f.l2().getId(), f.student().getId(), LessonProgressStatus.COMPLETED)).getCode());
        studentContentController.markDocRead(jwtFor(f.student()), f.l2().getId());
        contentService.updateLessonProgress(f.l2().getId(), f.student().getId(), LessonProgressStatus.COMPLETED);

        // Sequential checks stay enforced for ARCHIVED_STATIC (unless fast-tracked/completed)
        new TransactionTemplate(txManager).executeWithoutResult(s -> {
            Enrollment e = enrollments.findById(f.enrollment().getId()).orElseThrow();
            e.setStatus(EnrollmentStatus.ARCHIVED_STATIC);
            enrollments.save(e);
        });
        CourseOutlineResponse archivedOutline = contentService.getOutline(f.course().getId(), f.student().getId());
        var archivedL3 = archivedOutline.modules().getFirst().lessons().stream()
                .filter(l -> l.id().equals(f.l3().getId())).findFirst().orElseThrow();
        assertFalse(archivedL3.locked());
        assertTrue(archivedL3.fastTracked());

        // Weighted official grade excludes PRE_TEST: 80*0.6 + 50*0.4 = 68.0
        var standing = finalGradeService.standing(f.course(), f.enrollment());
        assertEquals(68.0, standing.finalPercent());
        assertEquals(1, standing.quizzesTotal());
    }

    @Test
    void qaVideoTimestampAndContentIssueFlagsWorkflow() {
        record Fixture(User admin, User gv, User otherGv, User student, Course course, Lesson lesson, Lesson otherLesson, AssignmentRubricCriterion criterion) {}
        Fixture f = new TransactionTemplate(txManager).execute(s -> {
            User admin = mkUser("adm-flg", UserRole.ADMIN);
            User gv = mkUser("gv-flg", UserRole.INSTRUCTOR);
            User otherGv = mkUser("gv2-flg", UserRole.INSTRUCTOR);
            User student = mkUser("stu-flg", UserRole.STUDENT);
            Course course = mkCourse(admin, null, LearningMode.FREE_NAVIGATION);
            Course otherCourse = mkCourse(admin, null, LearningMode.FREE_NAVIGATION);

            CourseInstructor ci = new CourseInstructor();
            ci.setId(new CourseInstructorId(course.getId(), gv.getId()));
            ci.setCourse(course); ci.setInstructor(gv);
            courseInstructors.save(ci);

            CourseModule m = new CourseModule(); m.setCourse(course); m.setTitle("M"); m.setPosition(0); em.persist(m);
            Lesson l = new Lesson(); l.setModule(m); l.setTitle("L"); l.setPosition(0); l = lessons.save(l);

            CourseModule om = new CourseModule(); om.setCourse(otherCourse); om.setTitle("OM"); om.setPosition(0); em.persist(om);
            Lesson ol = new Lesson(); ol.setModule(om); ol.setTitle("OL"); ol.setPosition(0); ol = lessons.save(ol);

            Assignment asn = new Assignment(); asn.setCourse(course); asn.setCreatedBy(admin); asn.setTitle("A");
            asn = assignments.save(asn);
            AssignmentRubricCriterion cr = new AssignmentRubricCriterion();
            cr.setAssignment(asn); cr.setTitle("Clarity"); cr.setMaxPoints(new BigDecimal("10.00")); cr.setPosition(0);
            em.persist(cr);

            Enrollment en = mkEnrollment(course, student, admin, EnrollmentStatus.ACTIVE);
            enrollments.save(en);
            return new Fixture(admin, gv, otherGv, student, course, l, ol, cr);
        });

        // Q&A videoTimestampSeconds requires lessonId
        assertEquals(ErrorCode.VALIDATION_FAILED, assertThrows(BusinessException.class,
                () -> messageService.post(f.course().getId(), f.student().getId(), "STUDENT", "Question", null, 45)).getCode());
        var msg = messageService.post(f.course().getId(), f.student().getId(), "STUDENT", "At 2:05", f.lesson().getId(), 125);
        assertEquals(125, msg.videoTimestampSeconds());

        // Non-instructor or unassigned instructor rejected
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(BusinessException.class,
                () -> teacherFlagController.create(jwtFor(f.student()), f.course().getId(),
                        new CreateContentFlagRequest(ContentFlagTargetType.LESSON, f.lesson().getId(), ContentFlagCategory.CONTENT_ERROR, "bad"))).getCode());
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(BusinessException.class,
                () -> teacherFlagController.create(jwtFor(f.otherGv()), f.course().getId(),
                        new CreateContentFlagRequest(ContentFlagTargetType.LESSON, f.lesson().getId(), ContentFlagCategory.CONTENT_ERROR, "bad"))).getCode());

        // Target from wrong course rejected
        assertEquals(ErrorCode.VALIDATION_FAILED, assertThrows(BusinessException.class,
                () -> teacherFlagController.create(jwtFor(f.gv()), f.course().getId(),
                        new CreateContentFlagRequest(ContentFlagTargetType.LESSON, f.otherLesson().getId(), ContentFlagCategory.CONTENT_ERROR, "wrong"))).getCode());

        // Valid flag on RUBRIC criterion
        var created = teacherFlagController.create(jwtFor(f.gv()), f.course().getId(),
                new CreateContentFlagRequest(ContentFlagTargetType.RUBRIC, f.criterion().getId(), ContentFlagCategory.RUBRIC_ISSUE, "Points mismatch"));
        assertEquals(ContentFlagStatus.OPEN, created.status());
        assertEquals(0L, created.version());

        Integer flagAudit = jdbc.queryForObject(
                "select count(*) from audit_logs where actor_id = ? and action = 'FLAG_CONTENT_ISSUE'",
                Integer.class, f.gv().getId());
        assertEquals(1, flagAudit);
        assertTrue(outboxEvents.findAll().stream().anyMatch(e -> e.getPayload().contains("flag:" + created.id() + ":")));

        // Admin list + filter
        assertEquals(1, adminFlagController.list(f.course().getId(), ContentFlagStatus.OPEN).size());
        assertTrue(adminFlagController.list(f.course().getId(), ContentFlagStatus.RESOLVED).isEmpty());

        // Stale version conflict
        assertEquals(ErrorCode.STALE_VERSION, assertThrows(BusinessException.class,
                () -> adminFlagController.resolve(jwtFor(f.admin()), created.id(),
                        new ResolveContentFlagRequest(ContentFlagStatus.RESOLVED, "Fixed", 99L))).getCode());

        // Resolve with current version -> RESOLVED + reporter outbox + audit log
        var resolved = adminFlagController.resolve(jwtFor(f.admin()), created.id(),
                new ResolveContentFlagRequest(ContentFlagStatus.RESOLVED, "Updated rubric", created.version()));
        assertEquals(ContentFlagStatus.RESOLVED, resolved.status());
        assertEquals("Updated rubric", resolved.resolutionNote());
        assertNotNull(resolved.resolvedAt());
        assertTrue(resolved.version() > created.version());

        Integer resolveAudit = jdbc.queryForObject(
                "select count(*) from audit_logs where actor_id = ? and action = 'RESOLVE_CONTENT_ISSUE'",
                Integer.class, f.admin().getId());
        assertEquals(1, resolveAudit);
        assertTrue(outboxEvents.findAll().stream().anyMatch(e -> e.getPayload().contains("flag_resolve:" + created.id() + ":")));
    }
}
