package com.oep.corelms;

import com.oep.corelms.config.MinioBucketInitializer;
import com.oep.corelms.dto.admin.*;
import com.oep.corelms.repository.*;
import com.oep.corelms.scheduler.DormantAccountScheduler;
import com.oep.corelms.service.*;
import com.oep.corelms.service.AccountPrivacyService.SubmitPrivacyRequest;
import com.oep.corelms.service.StreamHeartbeatService.HeartbeatRequest;
import com.oep.coremodel.entity.course.Subject;
import com.oep.coremodel.entity.enrollment.Certificate;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.registration.CourseInviteCode;
import com.oep.coremodel.enums.*;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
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
class Wave1PrivacyAndDormantTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.14");

    @MockBean
    private MinioBucketInitializer minioBucketInitializer;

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

    @Autowired UserRepository users;
    @Autowired AdminUserService adminUserService;
    @Autowired AccountPrivacyService privacyService;
    @Autowired DataPrivacyService dataPrivacy;
    @Autowired DormantAccountScheduler dormantScheduler;
    @Autowired AdminCourseService courseService;
    @Autowired AdminModuleService moduleService;
    @Autowired AdminLessonService lessonService;
    @Autowired AdminLessonContentService contentService;
    @Autowired StreamHeartbeatService streamHeartbeat;
    @Autowired VideoHeartbeatLogRepository heartbeatLogs;
    @Autowired SubjectRepository subjects;
    @Autowired CourseRepository courses;
    @Autowired CourseInviteCodeRepository inviteCodes;
    @Autowired EnrollmentRepository enrollments;
    @Autowired CertificateRepository certificates;
    @Autowired JdbcTemplate jdbc;

    @Test
    void selfLockAndAdminApprovedDeleteAnonymizeWhilePreservingAcademicRecords() {
        var root = users.findAll().stream().filter(u -> u.isRootAdmin()).findFirst().orElseThrow();

        // Root Admin cannot self-lock or request deletion
        var rootDenied = assertThrows(BusinessException.class,
                () -> privacyService.submit(root.getId(), new SubmitPrivacyRequest(PrivacyRequestType.LOCK, "Admin@12345", "Test")));
        assertEquals(ErrorCode.ROOT_ADMIN_PROTECTED, rootDenied.getCode());

        // Student self-lock immediately disables account
        var sLock = adminUserService.createStudent(new CreateStudentRequest("lock-" + UUID.randomUUID() + "@oep.local", "Lock Student"));
        var badPwd = assertThrows(BusinessException.class,
                () -> privacyService.submit(sLock.userId(), new SubmitPrivacyRequest(PrivacyRequestType.LOCK, "WrongPass1!", "Lock")));
        assertEquals(ErrorCode.INVALID_CURRENT_PASSWORD, badPwd.getCode());

        var lockRes = privacyService.submit(sLock.userId(), new SubmitPrivacyRequest(PrivacyRequestType.LOCK, sLock.temporaryPassword(), "Tam nghi"));
        assertEquals(PrivacyRequestStatus.APPROVED, lockRes.status());
        assertEquals(AccountStatus.DISABLED, users.findById(sLock.userId()).orElseThrow().getAccountStatus());

        // Student self-delete creates PENDING request, Admin approves -> PII anonymized, enrollment & certificate preserved
        var sDel = adminUserService.createStudent(new CreateStudentRequest("del-" + UUID.randomUUID() + "@oep.local", "Delete Student"));
        Subject sub = new Subject(); sub.setName("PrivSub-" + UUID.randomUUID()); sub = subjects.save(sub);
        var c = courseService.create(root.getId(), new CreateCourseRequest(
                sub.getId(), "Priv Course", "D", null, null, null, LearningMode.FREE_NAVIGATION, BigDecimal.ZERO, 50, 70));
        var m = moduleService.create(c.id(), new CreateModuleRequest("M1", "D", 0));
        var l = lessonService.create(m.id(), new CreateLessonRequest("L1", "D", 0, true));
        var lc = contentService.create(l.id(), root.getId(), new CreateLessonContentRequest(ContentType.TEXT, "Doc", 0, "Text", null));
        courseService.updateStatus(c.id(), CourseLifecycleStatus.PUBLISHED);

        var courseEntity = courses.getReferenceById(c.id());
        var ic = new CourseInviteCode();
        ic.setCourse(courseEntity); ic.setCode("PRV-" + UUID.randomUUID().toString().substring(0, 6)); ic.setCreatedBy(root);
        ic = inviteCodes.save(ic);
        Enrollment en = new Enrollment();
        en.setCourse(courseEntity); en.setStudent(users.getReferenceById(sDel.userId())); en.setInviteCode(ic); en.setStatus(EnrollmentStatus.COMPLETED);
        en = enrollments.save(en);
        Certificate cert = new Certificate();
        cert.setEnrollment(en); cert.setCertificateNumber("CERT-PRIV-" + UUID.randomUUID().toString().substring(0, 6));
        certificates.save(cert);

        streamHeartbeat.recordHeartbeat(sDel.userId(), "STUDENT",
                new HeartbeatRequest(l.id(), lc.id(), "dev-x", "sess-x", 20, 20, true), "dev-x");
        assertTrue(heartbeatLogs.countByUser_Id(sDel.userId()) >= 1);
        assertFalse(dataPrivacy.export(sDel.userId()).isEmpty());

        var delReq = privacyService.submit(sDel.userId(), new SubmitPrivacyRequest(PrivacyRequestType.DELETE, sDel.temporaryPassword(), "Xoa du lieu"));
        assertEquals(PrivacyRequestStatus.PENDING, delReq.status());

        var approved = privacyService.approveDelete(delReq.id(), root.getId(), "Da duyet");
        assertEquals(PrivacyRequestStatus.APPROVED, approved.status());
        assertEquals(0, heartbeatLogs.countByUser_Id(sDel.userId()));
        assertTrue(users.findById(sDel.userId()).orElseThrow().getEmail().endsWith("@anonymized.invalid"));
        assertTrue(enrollments.findById(en.getId()).isPresent());
        UUID enrollmentId = en.getId();
        assertEquals(1, certificates.findAll().stream().filter(ct -> ct.getEnrollment().getId().equals(enrollmentId)).count());
    }

    @Test
    void dormantSchedulerTransitions24MonthInactiveAndPurgesHeartbeatsWhileProtectingRootAdmin() {
        var root = users.findAll().stream().filter(u -> u.isRootAdmin()).findFirst().orElseThrow();
        var oldStudent = adminUserService.createStudent(new CreateStudentRequest("old-" + UUID.randomUUID() + "@oep.local", "Old Student"));
        var recentStudent = adminUserService.createStudent(new CreateStudentRequest("recent-" + UUID.randomUUID() + "@oep.local", "Recent Student"));

        Subject sub = new Subject(); sub.setName("DormSub-" + UUID.randomUUID()); sub = subjects.save(sub);
        var c = courseService.create(root.getId(), new CreateCourseRequest(
                sub.getId(), "Dorm Course", "D", null, null, null, LearningMode.FREE_NAVIGATION, BigDecimal.ZERO, 50, 70));
        var m = moduleService.create(c.id(), new CreateModuleRequest("M1", "D", 0));
        var l = lessonService.create(m.id(), new CreateLessonRequest("L1", "D", 0, true));
        var lc = contentService.create(l.id(), root.getId(), new CreateLessonContentRequest(ContentType.TEXT, "Doc", 0, "Text", null));
        courseService.updateStatus(c.id(), CourseLifecycleStatus.PUBLISHED);

        var courseEntity = courses.getReferenceById(c.id());
        var ic = new CourseInviteCode();
        ic.setCourse(courseEntity); ic.setCode("DRM-" + UUID.randomUUID().toString().substring(0, 6)); ic.setCreatedBy(root);
        ic = inviteCodes.save(ic);
        Enrollment en = new Enrollment();
        en.setCourse(courseEntity); en.setStudent(users.getReferenceById(oldStudent.userId())); en.setInviteCode(ic); en.setStatus(EnrollmentStatus.ACTIVE);
        enrollments.save(en);

        streamHeartbeat.recordHeartbeat(oldStudent.userId(), "STUDENT",
                new HeartbeatRequest(l.id(), lc.id(), "dev-d", "sess-d", 30, 30, true), "dev-d");
        assertEquals(1, heartbeatLogs.countByUser_Id(oldStudent.userId()));

        // Backdate last_login_at: oldStudent = 25 months ago, root = 30 months ago, recentStudent = 1 month ago
        jdbc.update("update users set last_login_at = now() - interval '25 months' where id = ?", oldStudent.userId());
        jdbc.update("update users set last_login_at = now() - interval '30 months' where id = ?", root.getId());
        jdbc.update("update users set last_login_at = now() - interval '1 months' where id = ?", recentStudent.userId());

        dormantScheduler.sweep();

        assertEquals(AccountStatus.DORMANT, users.findById(oldStudent.userId()).orElseThrow().getAccountStatus());
        assertEquals(0, heartbeatLogs.countByUser_Id(oldStudent.userId()));
        assertTrue(enrollments.findById(en.getId()).isPresent());

        assertEquals(AccountStatus.ACTIVE, users.findById(recentStudent.userId()).orElseThrow().getAccountStatus());
        assertEquals(AccountStatus.ACTIVE, users.findById(root.getId()).orElseThrow().getAccountStatus());
    }
}
