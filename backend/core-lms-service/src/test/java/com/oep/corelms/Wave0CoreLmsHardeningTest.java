package com.oep.corelms;

import com.oep.corelms.dto.admin.BroadcastRequest;
import com.oep.corelms.dto.admin.CreateCourseRequest;
import com.oep.corelms.dto.admin.CreateLessonContentRequest;
import com.oep.corelms.dto.admin.CreateLessonRequest;
import com.oep.corelms.dto.admin.CreateModuleRequest;
import com.oep.corelms.dto.auth.LoginRequest;
import com.oep.corelms.dto.auth.RegisterRequest;
import com.oep.corelms.repository.*;
import com.oep.corelms.service.*;
import com.oep.coremodel.entity.course.Subject;
import com.oep.coremodel.entity.enrollment.Certificate;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.enums.CourseLifecycleStatus;
import com.oep.coremodel.enums.EnrollmentStatus;
import com.oep.coremodel.enums.LearningMode;
import com.oep.coremodel.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.IllegalTransactionStateException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "oep.storage.endpoint=http://localhost:9000",
        "oep.storage.access-key=oep",
        "oep.storage.secret-key=oep_secret",
        "oep.storage.bucket=oep-content",
        "spring.rabbitmq.listener.simple.auto-startup=false"
})
@Testcontainers(disabledWithoutDocker = true)
class Wave0CoreLmsHardeningTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.14");

    @MockBean
    private com.oep.corelms.config.MinioBucketInitializer minioBucketInitializer;

    @DynamicPropertySource
    static void dbProps(DynamicPropertyRegistry registry) {
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        registry.add("oep.datasource.primary.jdbc-url", POSTGRES::getJdbcUrl);
        registry.add("oep.datasource.primary.username", POSTGRES::getUsername);
        registry.add("oep.datasource.primary.password", POSTGRES::getPassword);
        registry.add("oep.datasource.replica.jdbc-url", POSTGRES::getJdbcUrl);
        registry.add("oep.datasource.replica.username", POSTGRES::getUsername);
        registry.add("oep.datasource.replica.password", POSTGRES::getPassword);
    }

    @Autowired AuthService authService;
    @Autowired BroadcastService broadcastService;
    @Autowired OutboxEventRepository outboxEvents;
    @Autowired AuditLogService auditLogService;
    @Autowired SubjectRepository subjects;
    @Autowired CourseRepository courses;
    @Autowired UserRepository users;
    @Autowired AdminCourseService courseService;
    @Autowired AdminModuleService moduleService;
    @Autowired AdminLessonService lessonService;
    @Autowired AdminLessonContentService contentService;
    @Autowired LessonCompletionRuleRepository completionRules;
    @Autowired EnrollmentRepository enrollments;
    @Autowired CourseInviteCodeRepository inviteCodes;
    @Autowired CertificateRepository certificates;
    @Autowired CertificateService certificateService;

    @Test
    void authNormalizesEmailCaseAndBroadcastWritesOutbox() {
        var reg = authService.register(new RegisterRequest("  Student.Wave0@Example.COM ", "StrongPass123!", "Wave Zero", true));
        assertEquals("PENDING_VERIFICATION", reg.accountStatus());
        var u = users.findByEmail("student.wave0@example.com").orElseThrow();
        u.setAccountStatus(com.oep.coremodel.enums.AccountStatus.ACTIVE);
        users.save(u);

        var login = authService.login(new LoginRequest("STUDENT.WAVE0@example.com", "StrongPass123!"));
        assertNotNull(login.accessToken());

        long before = outboxEvents.count();
        int sent = broadcastService.broadcast(new BroadcastRequest(
                BroadcastRequest.Audience.STUDENTS, "Thong bao", "Noi dung"));
        assertTrue(sent >= 1);
        assertTrue(outboxEvents.count() >= before + sent);
    }

    @Test
    void auditLogMandatoryRejectsNonTransactionalCaller() {
        UUID anyUser = users.findAll().get(0).getId();
        assertThrows(IllegalTransactionStateException.class,
                () -> auditLogService.record(anyUser, "TEST", "USER", anyUser, Map.of()));
    }

    @Test
    void emptyCourseCannotPublishViaArchivedAndNewLessonGetsDefaultRule() {
        UUID adminId = users.findAll().stream().filter(u -> u.getRole().name().equals("ADMIN")).findFirst().orElseThrow().getId();
        Subject s = new Subject();
        s.setName("Subject-" + UUID.randomUUID());
        s = subjects.save(s);

        var course = courseService.create(adminId, new CreateCourseRequest(
                s.getId(), "Course W0", "Desc", 10, null, null, LearningMode.SEQUENTIAL, BigDecimal.ZERO, 50, 70));

        courseService.updateStatus(course.id(), CourseLifecycleStatus.ARCHIVED);
        assertThrows(BusinessException.class, () -> courseService.updateStatus(course.id(), CourseLifecycleStatus.PUBLISHED));

        var mod = moduleService.create(course.id(), new CreateModuleRequest("M1", "Desc", 0));
        var lesson = lessonService.create(mod.id(), new CreateLessonRequest("L1", "D", 0, true));
        assertTrue(completionRules.findByLesson_Id(lesson.id()).isPresent());
        contentService.create(lesson.id(), adminId, new CreateLessonContentRequest(
                com.oep.coremodel.enums.ContentType.TEXT, "Intro", 0, "Noi dung", null));

        var published = courseService.updateStatus(course.id(), CourseLifecycleStatus.PUBLISHED);
        assertEquals(CourseLifecycleStatus.PUBLISHED, published.lifecycleStatus());
    }

    @Test
    void publicCertificateVerifyDoesNotExposeStudentEmail() {
        authService.register(new RegisterRequest("cert.priv@example.com", "StrongPass123!", "Cert User", true));
        UUID studentId = users.findByEmail("cert.priv@example.com").orElseThrow().getId();
        UUID adminId = users.findAll().stream().filter(u -> u.getRole().name().equals("ADMIN")).findFirst().orElseThrow().getId();
        Subject s = new Subject();
        s.setName("CertSub-" + UUID.randomUUID());
        s = subjects.save(s);
        var course = courseService.create(adminId, new CreateCourseRequest(
                s.getId(), "Cert Course", "Desc", null, null, null, LearningMode.SEQUENTIAL, BigDecimal.ZERO, 50, 70));

        var courseEntity = courses.getReferenceById(course.id());
        var ic = new com.oep.coremodel.entity.registration.CourseInviteCode();
        ic.setCourse(courseEntity);
        ic.setCode("CERTW0-" + UUID.randomUUID().toString().substring(0, 6));
        ic.setCreatedBy(users.getReferenceById(adminId));
        ic = inviteCodes.save(ic);

        Enrollment en = new Enrollment();
        en.setCourse(courseEntity);
        en.setStudent(users.getReferenceById(studentId));
        en.setInviteCode(ic);
        en.setStatus(EnrollmentStatus.COMPLETED);
        en = enrollments.save(en);

        Certificate cert = new Certificate();
        cert.setEnrollment(en);
        cert.setCertificateNumber("CERT-WAVE0TST");
        certificates.save(cert);

        var verified = certificateService.verify("CERT-WAVE0TST");
        assertNull(verified.studentEmail());
        assertEquals("Cert User", verified.studentFullName());
    }
}
