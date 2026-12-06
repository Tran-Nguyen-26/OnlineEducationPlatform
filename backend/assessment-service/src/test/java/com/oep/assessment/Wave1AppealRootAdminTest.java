package com.oep.assessment;

import com.oep.assessment.dto.AppealDtos;
import com.oep.assessment.dto.GradeSubmissionRequest;
import com.oep.assessment.repository.*;
import com.oep.assessment.service.*;
import com.oep.coremodel.entity.assignment.Assignment;
import com.oep.coremodel.entity.course.*;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.identity.UserProfile;
import com.oep.coremodel.entity.registration.CourseInviteCode;
import com.oep.coremodel.enums.*;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import software.amazon.awssdk.services.s3.S3Client;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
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
class Wave1AppealRootAdminTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.14");

    @MockBean private JwtDecoder jwtDecoder;
    @MockBean private S3Client s3Client;
    @MockBean private NotificationPublisher notificationPublisher;

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        String migrationDir = Files.isDirectory(Path.of("../core-lms-service/src/main/resources/db/migration"))
                ? "filesystem:../core-lms-service/src/main/resources/db/migration"
                : "filesystem:core-lms-service/src/main/resources/db/migration";
        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations(migrationDir)
                .load()
                .migrate();
        registry.add("oep.datasource.primary.jdbc-url", POSTGRES::getJdbcUrl);
        registry.add("oep.datasource.primary.username", POSTGRES::getUsername);
        registry.add("oep.datasource.primary.password", POSTGRES::getPassword);
        registry.add("oep.datasource.replica.jdbc-url", POSTGRES::getJdbcUrl);
        registry.add("oep.datasource.replica.username", POSTGRES::getUsername);
        registry.add("oep.datasource.replica.password", POSTGRES::getPassword);
    }

    @Autowired UserRepository users;
    @Autowired UserProfileRepository profiles;
    @Autowired CourseRepository courses;
    @Autowired CourseInstructorRepository courseInstructors;
    @Autowired EnrollmentRepository enrollments;
    @Autowired AssignmentRepository assignments;
    @Autowired AssignmentSubmissionService submissionService;
    @Autowired TeacherGradingService gradingService;
    @Autowired AppealService appealService;
    @Autowired JdbcTemplate jdbc;
    @Autowired jakarta.persistence.EntityManager em;
    @Autowired PlatformTransactionManager txManager;

    @Test
    void onlyRootAdminMayExecuteSingleInstructorAppealFallbackWithHighAudit() {
        record Fixture(User rootAdmin, User ordinaryAdmin, User gv1, User student, Assignment assignment) {}
        Fixture f = new TransactionTemplate(txManager).execute(s -> {
            User root = mkUser("root@w1.local", UserRole.ADMIN, true, "Root Admin");
            User ordinary = mkUser("admin2@w1.local", UserRole.ADMIN, false, "Ordinary Admin");
            User gv = mkUser("gv@w1.local", UserRole.INSTRUCTOR, false, "GV Sole");
            User st = mkUser("st@w1.local", UserRole.STUDENT, false, "Student");

            Subject sub = new Subject();
            sub.setName("Ly W1");
            em.persist(sub);

            Course c = new Course();
            c.setTitle("Course Sole GV");
            c.setSubject(sub);
            c.setCreatedBy(root);
            c.setLifecycleStatus(CourseLifecycleStatus.PUBLISHED);
            c = courses.save(c);

            CourseInstructor ci = new CourseInstructor();
            ci.setId(new CourseInstructorId(c.getId(), gv.getId()));
            ci.setCourse(c);
            ci.setInstructor(gv);
            courseInstructors.save(ci);

            CourseInviteCode ic = new CourseInviteCode();
            ic.setCourse(c);
            ic.setCode("W1-" + UUID.randomUUID().toString().substring(0, 6));
            ic.setCreatedBy(root);
            em.persist(ic);

            Enrollment en = new Enrollment();
            en.setCourse(c);
            en.setStudent(st);
            en.setInviteCode(ic);
            en.setStatus(EnrollmentStatus.ACTIVE);
            enrollments.save(en);

            Assignment a = new Assignment();
            a.setCourse(c);
            a.setCreatedBy(root);
            a.setTitle("Essay W1");
            a.setMaxSubmissions(1);
            a.setAllowText(true);
            a.setMaxScore(BigDecimal.TEN);
            a = assignments.save(a);
            return new Fixture(root, ordinary, gv, st, a);
        });

        var sub = submissionService.submitText(f.assignment().getId(), f.student().getId(), "Bai lam");
        gradingService.grade(sub.id(), f.gv1().getId(), "INSTRUCTOR",
                new GradeSubmissionRequest(BigDecimal.valueOf(5), "Initial", 0L));
        var appeal = appealService.create(f.student().getId(),
                new AppealDtos.CreateRequest("ASSIGNMENT_SUBMISSION", sub.id(), "Xin xem lai"));

        // Ordinary ADMIN rejected even though Subject has only 1 instructor
        var denied = assertThrows(BusinessException.class, () -> appealService.resolve(
                appeal.id(), f.ordinaryAdmin().getId(), "ADMIN",
                new AppealDtos.ResolveRequest(true, "Ordinary admin cannot resolve", BigDecimal.valueOf(8))));
        assertEquals(ErrorCode.FORBIDDEN, denied.getCode());

        // Root Admin allowed & high-severity audit recorded
        var resolved = appealService.resolve(
                appeal.id(), f.rootAdmin().getId(), "ADMIN",
                new AppealDtos.ResolveRequest(true, "Root admin fallback resolve", BigDecimal.valueOf(8)));
        assertEquals("ACCEPTED", resolved.status());

        String meta = jdbc.queryForObject(
                "select metadata::text from audit_logs where target_id = ? and action = 'APPEAL_RESOLVE_ADMIN_FALLBACK'",
                String.class, appeal.id());
        assertNotNull(meta);
        assertTrue(meta.contains("\"severity\":\"HIGH\"") || meta.contains("\"severity\": \"HIGH\""));
        assertTrue(meta.contains("\"rootAdminFallback\":true") || meta.contains("\"rootAdminFallback\": true"));
    }

    private User mkUser(String email, UserRole role, boolean root, String name) {
        User u = new User();
        u.setEmail(email);
        u.setRole(role);
        u.setRootAdmin(root);
        u.setAccountStatus(AccountStatus.ACTIVE);
        u = users.save(u);
        UserProfile p = new UserProfile();
        p.setUser(u);
        p.setFullName(name);
        profiles.save(p);
        return u;
    }
}
