package com.oep.corelms;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JWSObject;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.oep.corelms.config.MinioBucketInitializer;
import com.oep.corelms.dto.student.CourseSurveyDtos.CourseSurveyRequest;
import com.oep.corelms.repository.*;
import com.oep.corelms.security.JwtKeyService;
import com.oep.corelms.security.JwtTokenService;
import com.oep.corelms.service.CertificateService;
import com.oep.corelms.service.ReportService;
import com.oep.coremodel.entity.course.*;
import com.oep.coremodel.entity.enrollment.Certificate;
import com.oep.coremodel.entity.enrollment.CourseSurvey;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.enrollment.LessonProgress;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.identity.UserProfile;
import com.oep.coremodel.entity.quiz.*;
import com.oep.coremodel.entity.registration.CourseInviteCode;
import com.oep.coremodel.enums.*;
import com.sun.net.httpserver.HttpServer;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "oep.storage.endpoint=http://localhost:9000",
        "oep.storage.access-key=oep",
        "oep.storage.secret-key=oep_secret",
        "oep.storage.bucket=oep-content",
        "spring.rabbitmq.listener.simple.auto-startup=false",
        "oep.ai-tutor.enabled=true",
        "oep.ai-tutor.service-jwt-secret=test-ai-tutor-secret-key-minimum-32-bytes-long"
})
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
class Wave4BadgesAnalyticsTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.14");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    static HttpServer finOpsMockServer;
    static volatile boolean finOpsFail = false;

    @MockBean
    private MinioBucketInitializer minioBucketInitializer;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) throws IOException {
        finOpsMockServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        finOpsMockServer.createContext("/", exchange -> {
            if (finOpsFail) {
                exchange.sendResponseHeaders(503, -1);
                exchange.close();
                return;
            }
            byte[] payload = """
                    {
                      "totalTurns": 18,
                      "answeredTurns": 14,
                      "abstainedTurns": 2,
                      "fallbackTurns": 2,
                      "inputTokens": 4200,
                      "outputTokens": 1800,
                      "estimatedCostUsd": 0.0425,
                      "avgLatencyMs": 812.5,
                      "p95LatencyMs": 1950.0,
                      "daily": [
                        {"date": "2026-11-29", "turns": 18, "inputTokens": 4200, "outputTokens": 1800, "estimatedCostUsd": 0.0425}
                      ]
                    }
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, payload.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(payload);
            }
        });
        finOpsMockServer.start();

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
        registry.add("oep.ai-tutor.base-url", () -> "http://127.0.0.1:" + finOpsMockServer.getAddress().getPort());
    }

    @AfterAll
    static void stopMockServer() {
        if (finOpsMockServer != null) {
            finOpsMockServer.stop(0);
        }
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JwtKeyService jwtKeyService;
    @Autowired JwtTokenService jwtTokenService;
    @Autowired CertificateService certificateService;
    @Autowired ReportService reportService;

    @Autowired UserRepository users;
    @Autowired UserProfileRepository profiles;
    @Autowired SubjectRepository subjects;
    @Autowired CourseRepository courses;
    @Autowired CourseModuleRepository modules;
    @Autowired LessonRepository lessons;
    @Autowired LessonProgressRepository lessonProgress;
    @Autowired CourseInviteCodeRepository inviteCodes;
    @Autowired EnrollmentRepository enrollments;
    @Autowired CourseInstructorRepository courseInstructors;
    @Autowired CertificateRepository certificates;
    @Autowired CourseSurveyRepository courseSurveys;
    @Autowired LearningOutcomeRepository learningOutcomes;
    @Autowired QuizRepository quizzes;
    @Autowired QuestionRepository questions;
    @Autowired QuestionOptionRepository options;
    @Autowired QuizQuestionRepository quizQuestions;
    @Autowired QuizAttemptRepository quizAttempts;
    @Autowired QuizAnswerRepository quizAnswers;
    @Autowired QuizResultRepository quizResults;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;
    @Autowired PlatformTransactionManager txManager;

    private User mkUser(String prefix, UserRole role, String fullName) {
        User u = new User();
        u.setEmail(prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@w4.local");
        u.setRole(role);
        u.setAccountStatus(AccountStatus.ACTIVE);
        u.setEmailVerifiedAt(Instant.now());
        u = users.save(u);
        UserProfile p = new UserProfile();
        p.setUser(u);
        p.setFullName(fullName);
        profiles.save(p);
        return u;
    }

    private Enrollment mkEnrollment(Course c, User student, User admin, EnrollmentStatus status) {
        CourseInviteCode ic = new CourseInviteCode();
        ic.setCourse(c);
        ic.setCode("W4-" + UUID.randomUUID().toString().substring(0, 6));
        ic.setCreatedBy(admin);
        ic = inviteCodes.save(ic);
        Enrollment en = new Enrollment();
        en.setCourse(c);
        en.setStudent(student);
        en.setInviteCode(ic);
        en.setStatus(status);
        return enrollments.save(en);
    }

    @Test
    void surveyAutoCompletesIssuesOpenBadge3AndVerifiesZeroEmailWithRs256Jws() throws Exception {
        record Fixture(User admin, User student, Course course, Lesson lesson, Enrollment enrollment) {}
        Fixture f = new TransactionTemplate(txManager).execute(s -> {
            User admin = mkUser("adm-ob3", UserRole.ADMIN, "Admin OB3");
            User student = mkUser("stu-ob3", UserRole.STUDENT, "Nguyen Van Badge");
            Subject sub = new Subject();
            sub.setName("Software Engineering");
            sub = subjects.save(sub);

            Course c = new Course();
            c.setSubject(sub);
            c.setTitle("Kiến trúc Hệ thống Phân tán");
            c.setCreatedBy(admin);
            c.setLifecycleStatus(CourseLifecycleStatus.PUBLISHED);
            c.setPassingPercent(70);
            c = courses.save(c);

            CourseModule m = new CourseModule();
            m.setCourse(c);
            m.setTitle("Module 1");
            m.setPosition(0);
            em.persist(m);

            Lesson l = new Lesson();
            l.setModule(m);
            l.setTitle("Lesson 1");
            l.setPosition(0);
            l.setRequired(true);
            l = lessons.save(l);

            Enrollment en = mkEnrollment(c, student, admin, EnrollmentStatus.ACTIVE);

            // Student has completed required lesson and scored 80% on official POST_TEST
            LessonProgress lp = new LessonProgress();
            lp.setEnrollment(en);
            lp.setLesson(l);
            lp.setStatus(LessonProgressStatus.COMPLETED);
            lp.setWatchedPercent(100);
            lp.setCompletedAt(Instant.now());
            lessonProgress.save(lp);

            Quiz postTest = new Quiz();
            postTest.setCourse(c);
            postTest.setCreatedBy(admin);
            postTest.setTitle("Final Assessment");
            postTest.setQuizType(QuizType.POST_TEST);
            postTest.setWeightPercent(new BigDecimal("100.00"));
            postTest = quizzes.save(postTest);

            Question q = new Question();
            q.setQuestionType(QuestionType.SINGLE_CHOICE);
            q.setQuestionText("CAP theorem?");
            q = questions.save(q);

            QuizQuestion qq = new QuizQuestion();
            qq.setId(new QuizQuestionId(postTest.getId(), q.getId()));
            qq.setQuiz(postTest);
            qq.setQuestion(q);
            qq.setPoints(BigDecimal.TEN);
            quizQuestions.save(qq);

            QuizAttempt att = new QuizAttempt();
            att.setQuiz(postTest);
            att.setEnrollment(en);
            att.setAttemptNumber(1);
            att.setStatus(QuizAttemptStatus.GRADED);
            att.setSubmittedAt(Instant.now());
            att = quizAttempts.save(att);

            QuizResult res = new QuizResult();
            res.setAttempt(att);
            res.setAutoScore(new BigDecimal("8.00"));
            res.setFinalScore(new BigDecimal("8.00"));
            quizResults.save(res);

            return new Fixture(admin, student, c, l, en);
        });

        String studentBearer = "Bearer " + jwtTokenService.issueAccessToken(f.student(), false);
        String adminBearer = "Bearer " + jwtTokenService.issueAccessToken(f.admin(), false);

        // 1. Survey status before submission: submitted=false, eligible=true
        mvc.perform(get("/api/courses/{courseId}/survey/me", f.course().getId()).header("Authorization", studentBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.submitted").value(false))
                .andExpect(jsonPath("$.eligible").value(true))
                .andExpect(jsonPath("$.survey").doesNotExist());

        // 1b. Direct manual completion without CSAT/NPS survey is rejected
        mvc.perform(post("/api/courses/{courseId}/complete", f.course().getId()).header("Authorization", studentBearer))
                .andExpect(status().isConflict());

        // 2. Validation rejects invalid CSAT/NPS bounds
        mvc.perform(post("/api/courses/{courseId}/survey", f.course().getId())
                        .header("Authorization", studentBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(new CourseSurveyRequest(6, 9, "Bad CSAT"))))
                .andExpect(status().isBadRequest());

        // 3. Valid survey submission auto-completes enrollment and issues Open Badge 3.0 certificate
        String submitJson = mvc.perform(post("/api/courses/{courseId}/survey", f.course().getId())
                        .header("Authorization", studentBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(new CourseSurveyRequest(5, 10, "Khóa học rất thực tế!"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.completedNow").value(true))
                .andExpect(jsonPath("$.certificateNumber").isString())
                .andExpect(jsonPath("$.survey.csatScore").value(5))
                .andExpect(jsonPath("$.survey.npsScore").value(10))
                .andReturn().getResponse().getContentAsString();

        String certNumber = mapper.readTree(submitJson).path("certificateNumber").asText();
        assertFalse(certNumber.isBlank());

        // Completion status reflects completed=true & surveySubmitted=true
        mvc.perform(get("/api/courses/{courseId}/completion", f.course().getId()).header("Authorization", studentBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.completed").value(true))
                .andExpect(jsonPath("$.surveySubmitted").value(true));

        // AuditLog contains SUBMIT_COURSE_SURVEY
        Integer auditCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE actor_id = ? AND action = 'SUBMIT_COURSE_SURVEY'",
                Integer.class, f.student().getId());
        assertEquals(1, auditCount);

        // 4. Public verify endpoint & Open Badges 3.0 endpoints (unauthenticated!)
        String verifyBody = mvc.perform(get("/api/certificates/verify/{code}", certNumber))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.certificateNumber").value(certNumber))
                .andExpect(jsonPath("$.studentEmail").doesNotExist())
                .andExpect(jsonPath("$.studentFullName").value("Nguyen Van Badge"))
                .andExpect(jsonPath("$.finalPercent").value(80.0))
                .andExpect(jsonPath("$.signatureValid").value(true))
                .andExpect(jsonPath("$.revoked").value(false))
                .andExpect(jsonPath("$.badgeKid").isString())
                .andExpect(jsonPath("$.openBadgeUrl").value("/api/certificates/verify/" + certNumber + "/badge.json"))
                .andExpect(jsonPath("$.openBadgeJson['@context'][0]").value("https://www.w3.org/ns/credentials/v2"))
                .andExpect(jsonPath("$.openBadgeJson['@context'][1]").value("https://purl.imsglobal.org/spec/ob/v3p0/context-3.0.3.json"))
                .andExpect(jsonPath("$.openBadgeJson.type[0]").value("VerifiableCredential"))
                .andExpect(jsonPath("$.openBadgeJson.type[1]").value("OpenBadgeCredential"))
                .andExpect(jsonPath("$.openBadgeJson.credentialSubject.id").value(startsWith("urn:oep:learner:")))
                .andExpect(jsonPath("$.openBadgeJson.credentialSubject.name").value("Nguyen Van Badge"))
                .andReturn().getResponse().getContentAsString();

        // GAP-03 / INV-16: ZERO email leakage anywhere in verify response, JSON-LD, or JWT
        assertFalse(verifyBody.contains(f.student().getEmail()));

        String compactJwt = mapper.readTree(verifyBody).path("openBadgeJwt").asText();
        String jwksBody = mvc.perform(get("/api/public/open-badges/jwks.json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.keys[0].kty").value("RSA"))
                .andReturn().getResponse().getContentAsString();

        JWKSet publicJwks = JWKSet.parse(jwksBody);
        JWSObject parsedJws = JWSObject.parse(compactJwt);
        RSAKey key = (RSAKey) publicJwks.getKeyByKeyId(parsedJws.getHeader().getKeyID());
        assertNotNull(key);
        assertTrue(parsedJws.verify(new RSASSAVerifier(key.toRSAPublicKey())));
        assertFalse(parsedJws.getPayload().toString().contains(f.student().getEmail()));

        // Raw badge.json & public issuer profile
        mvc.perform(get("/api/certificates/verify/{code}/badge.json", certNumber))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type[1]").value("OpenBadgeCredential"))
                .andExpect(jsonPath("$.issuer.id").value(endsWith("/api/public/open-badges/issuer")));

        mvc.perform(get("/api/public/open-badges/issuer"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type[0]").value("Profile"))
                .andExpect(jsonPath("$.id").value(endsWith("/api/public/open-badges/issuer")));

        // 5. Non-admin cannot revoke; Admin revokes via API + AuditLog + idempotency guard; tampered JWS reports signatureValid=false
        mvc.perform(post("/api/admin/certificates/{code}/revoke", certNumber)
                        .header("Authorization", studentBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Not admin\"}"))
                .andExpect(status().isForbidden());

        mvc.perform(post("/api/admin/certificates/{code}/revoke", certNumber)
                        .header("Authorization", adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Academic misconduct\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revoked").value(true))
                .andExpect(jsonPath("$.revocationReason").value("Academic misconduct"));

        mvc.perform(post("/api/admin/certificates/{code}/revoke", certNumber)
                        .header("Authorization", adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Duplicate revoke\"}"))
                .andExpect(status().isConflict());

        Integer revokeAuditCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE actor_id = ? AND action = 'REVOKE_CERTIFICATE'",
                Integer.class, f.admin().getId());
        assertEquals(1, revokeAuditCount);

        new TransactionTemplate(txManager).executeWithoutResult(s -> {
            Certificate cert = certificates.findByCertificateNumber(certNumber).orElseThrow();
            cert.setOpenBadgeJwt(cert.getOpenBadgeJwt() + "tampered");
            certificates.save(cert);
        });
        mvc.perform(get("/api/certificates/verify/{code}", certNumber))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revoked").value(true))
                .andExpect(jsonPath("$.revocationReason").value("Academic misconduct"))
                .andExpect(jsonPath("$.signatureValid").value(false));

        // 6. Legacy certificate without openBadgeJson is lazily signed & persisted on verify
        String legacyCode = "CERT-LEGACY01";
        new TransactionTemplate(txManager).executeWithoutResult(s -> {
            User legacyStudent = mkUser("stu-leg", UserRole.STUDENT, "Legacy Student");
            Enrollment legEn = mkEnrollment(f.course(), legacyStudent, f.admin(), EnrollmentStatus.COMPLETED);
            Certificate legCert = new Certificate();
            legCert.setEnrollment(legEn);
            legCert.setCertificateNumber(legacyCode);
            certificates.save(legCert);
        });
        mvc.perform(get("/api/certificates/verify/{code}", legacyCode))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.signatureValid").value(true))
                .andExpect(jsonPath("$.openBadgeJson.credentialSubject.name").value("Legacy Student"));
    }

    @Test
    void courseAnalyticsCoversDropOffLearningGainLoMasteryCsatNpsAiFinOpsAndArchivedReport() throws Exception {
        record Fixture(User admin, User gv, User stu1, Course course) {}
        Fixture f = new TransactionTemplate(txManager).execute(s -> {
            User admin = mkUser("adm-an", UserRole.ADMIN, "Admin An");
            User gv = mkUser("gv-an", UserRole.INSTRUCTOR, "GV An");
            User stu1 = mkUser("stu1-an", UserRole.STUDENT, "Stu 1");
            User stu2 = mkUser("stu2-an", UserRole.STUDENT, "Stu 2");
            User stuArchived = mkUser("stu3-an", UserRole.STUDENT, "Stu Archived");
            User stuWithdrawn = mkUser("stu4-an", UserRole.STUDENT, "Stu Withdrawn");

            Subject sub = new Subject();
            sub.setName("Analytics Sub");
            sub = subjects.save(sub);

            Course c = new Course();
            c.setSubject(sub);
            c.setTitle("Analytics Course");
            c.setCreatedBy(admin);
            c.setLifecycleStatus(CourseLifecycleStatus.PUBLISHED);
            c = courses.save(c);

            CourseInstructor ci = new CourseInstructor();
            ci.setId(new CourseInstructorId(c.getId(), gv.getId()));
            ci.setCourse(c);
            ci.setInstructor(gv);
            courseInstructors.save(ci);

            LearningOutcome lo1 = new LearningOutcome();
            lo1.setCourse(c); lo1.setCode("LO1"); lo1.setTitle("Core Concepts");
            lo1.setBloomLevel(BloomLevel.UNDERSTAND); lo1.setPosition(0);
            lo1 = learningOutcomes.save(lo1);

            LearningOutcome lo2 = new LearningOutcome();
            lo2.setCourse(c); lo2.setCode("LO2"); lo2.setTitle("Applied Design");
            lo2.setBloomLevel(BloomLevel.APPLY); lo2.setPosition(1);
            lo2 = learningOutcomes.save(lo2);

            CourseModule m = new CourseModule();
            m.setCourse(c); m.setTitle("Mod 1"); m.setPosition(0);
            em.persist(m);

            Lesson l1 = new Lesson(); l1.setModule(m); l1.setTitle("Lesson A"); l1.setPosition(0); l1 = lessons.save(l1);
            Lesson l2 = new Lesson(); l2.setModule(m); l2.setTitle("Lesson B"); l2.setPosition(1); l2 = lessons.save(l2);

            Enrollment e1 = mkEnrollment(c, stu1, admin, EnrollmentStatus.COMPLETED);
            Enrollment e2 = mkEnrollment(c, stu2, admin, EnrollmentStatus.ACTIVE);
            Enrollment e3 = mkEnrollment(c, stuArchived, admin, EnrollmentStatus.ARCHIVED_STATIC);
            Enrollment e4 = mkEnrollment(c, stuWithdrawn, admin, EnrollmentStatus.WITHDRAWN);

            // Lesson progress: 3 enrolled (e1, e2, e3; e4 WITHDRAWN excluded)
            // L1: e1 COMPLETED (100%), e2 IN_PROGRESS (50%), e3 COMPLETED (90%) -> avg=(100+50+90)/3=80.0, completed=2/3 (66.7%), dropOff=33.3%
            LessonProgress p11 = new LessonProgress(); p11.setEnrollment(e1); p11.setLesson(l1); p11.setStatus(LessonProgressStatus.COMPLETED); p11.setWatchedPercent(100); p11.setStartedAt(Instant.now()); lessonProgress.save(p11);
            LessonProgress p21 = new LessonProgress(); p21.setEnrollment(e2); p21.setLesson(l1); p21.setStatus(LessonProgressStatus.IN_PROGRESS); p21.setWatchedPercent(50); p21.setStartedAt(Instant.now()); lessonProgress.save(p21);
            LessonProgress p31 = new LessonProgress(); p31.setEnrollment(e3); p31.setLesson(l1); p31.setStatus(LessonProgressStatus.COMPLETED); p31.setWatchedPercent(90); p31.setStartedAt(Instant.now()); lessonProgress.save(p31);
            LessonProgress p41 = new LessonProgress(); p41.setEnrollment(e4); p41.setLesson(l1); p41.setStatus(LessonProgressStatus.COMPLETED); p41.setWatchedPercent(100); p41.setStartedAt(Instant.now()); lessonProgress.save(p41);

            // Paired PRE_TEST & POST_TEST / MASS_EXAM:
            // e1: PRE=40%, POST=85% (gain +45)
            // e2: PRE=60%, MASS=90% (gain +30)
            // Avg pre = 50.0, avg post = 87.5, avg gain = 37.5, normalizedGain = (87.5-50)/(100-50) = 0.75
            Question qLo1 = new Question(); qLo1.setQuestionType(QuestionType.SINGLE_CHOICE); qLo1.setQuestionText("Q LO1"); qLo1.setLearningOutcome(lo1);
            qLo1 = questions.save(qLo1);
            QuestionOption optWrong = new QuestionOption();
            optWrong.setQuestion(qLo1); optWrong.setOptionText("Wrong"); optWrong.setCorrect(false); optWrong.setPosition(0);
            optWrong = options.save(optWrong);

            Question qLo2 = new Question(); qLo2.setQuestionType(QuestionType.SINGLE_CHOICE); qLo2.setQuestionText("Q LO2"); qLo2.setLearningOutcome(lo2);
            qLo2 = questions.save(qLo2);

            Quiz pre = new Quiz(); pre.setCourse(c); pre.setCreatedBy(admin); pre.setTitle("Pre"); pre.setQuizType(QuizType.PRE_TEST); pre = quizzes.save(pre);
            QuizQuestion qqPre1 = new QuizQuestion(); qqPre1.setId(new QuizQuestionId(pre.getId(), qLo1.getId())); qqPre1.setQuiz(pre); qqPre1.setQuestion(qLo1); qqPre1.setPoints(BigDecimal.TEN); quizQuestions.save(qqPre1);

            Quiz post = new Quiz(); post.setCourse(c); post.setCreatedBy(admin); post.setTitle("Post"); post.setQuizType(QuizType.POST_TEST); post = quizzes.save(post);
            QuizQuestion qqPost2 = new QuizQuestion(); qqPost2.setId(new QuizQuestionId(post.getId(), qLo2.getId())); qqPost2.setQuiz(post); qqPost2.setQuestion(qLo2); qqPost2.setPoints(BigDecimal.TEN); quizQuestions.save(qqPost2);

            Quiz mass = new Quiz(); mass.setCourse(c); mass.setCreatedBy(admin); mass.setTitle("Mass"); mass.setQuizType(QuizType.MASS_EXAM); mass = quizzes.save(mass);
            QuizQuestion qqMass1 = new QuizQuestion(); qqMass1.setId(new QuizQuestionId(mass.getId(), qLo1.getId())); qqMass1.setQuiz(mass); qqMass1.setQuestion(qLo1); qqMass1.setPoints(BigDecimal.TEN); quizQuestions.save(qqMass1);
            QuizQuestion qqMass2 = new QuizQuestion(); qqMass2.setId(new QuizQuestionId(mass.getId(), qLo2.getId())); qqMass2.setQuiz(mass); qqMass2.setQuestion(qLo2); qqMass2.setPoints(BigDecimal.TEN); qqMass2.setPosition(1); quizQuestions.save(qqMass2);

            // e1 attempts
            QuizAttempt e1Pre = new QuizAttempt(); e1Pre.setQuiz(pre); e1Pre.setEnrollment(e1); e1Pre.setAttemptNumber(1); e1Pre.setStatus(QuizAttemptStatus.GRADED); e1Pre = quizAttempts.save(e1Pre);
            QuizResult e1PreRes = new QuizResult(); e1PreRes.setAttempt(e1Pre); e1PreRes.setAutoScore(new BigDecimal("4.00")); e1PreRes.setFinalScore(new BigDecimal("4.00")); quizResults.save(e1PreRes);
            QuizAnswer a1 = new QuizAnswer(); a1.setAttempt(e1Pre); a1.setQuestion(qLo1); a1.setCorrect(true); a1.setAwardedScore(BigDecimal.TEN); quizAnswers.save(a1);

            QuizAttempt e1Post = new QuizAttempt(); e1Post.setQuiz(post); e1Post.setEnrollment(e1); e1Post.setAttemptNumber(1); e1Post.setStatus(QuizAttemptStatus.GRADED); e1Post = quizAttempts.save(e1Post);
            QuizResult e1PostRes = new QuizResult(); e1PostRes.setAttempt(e1Post); e1PostRes.setAutoScore(new BigDecimal("8.50")); e1PostRes.setFinalScore(new BigDecimal("8.50")); quizResults.save(e1PostRes);
            QuizAnswer a2 = new QuizAnswer(); a2.setAttempt(e1Post); a2.setQuestion(qLo2); a2.setCorrect(true); a2.setAwardedScore(BigDecimal.TEN); quizAnswers.save(a2);

            // e2 attempts
            QuizAttempt e2Pre = new QuizAttempt(); e2Pre.setQuiz(pre); e2Pre.setEnrollment(e2); e2Pre.setAttemptNumber(1); e2Pre.setStatus(QuizAttemptStatus.GRADED); e2Pre = quizAttempts.save(e2Pre);
            QuizResult e2PreRes = new QuizResult(); e2PreRes.setAttempt(e2Pre); e2PreRes.setAutoScore(new BigDecimal("6.00")); e2PreRes.setFinalScore(new BigDecimal("6.00")); quizResults.save(e2PreRes);
            QuizAnswer a3 = new QuizAnswer(); a3.setAttempt(e2Pre); a3.setQuestion(qLo1); a3.setCorrect(true); a3.setAwardedScore(BigDecimal.TEN); quizAnswers.save(a3);

            QuizAttempt e2Mass = new QuizAttempt(); e2Mass.setQuiz(mass); e2Mass.setEnrollment(e2); e2Mass.setAttemptNumber(1); e2Mass.setStatus(QuizAttemptStatus.GRADED); e2Mass = quizAttempts.save(e2Mass);
            QuizResult e2MassRes = new QuizResult(); e2MassRes.setAttempt(e2Mass); e2MassRes.setAutoScore(new BigDecimal("18.00")); e2MassRes.setFinalScore(new BigDecimal("18.00")); quizResults.save(e2MassRes);
            QuizAnswer a4 = new QuizAnswer(); a4.setAttempt(e2Mass); a4.setQuestion(qLo2); a4.setCorrect(false); a4.setAwardedScore(BigDecimal.ZERO); quizAnswers.save(a4);

            // Surveys: e1 (CSAT=5, NPS=10 promoter), e2 (CSAT=4, NPS=8 passive), e3 (CSAT=3, NPS=4 detractor)
            // NPS = (1 - 1) * 100 / 3 = 0.0, avgCsat = 4.0
            CourseSurvey s1 = new CourseSurvey(); s1.setEnrollment(e1); s1.setCourse(c); s1.setStudent(stu1); s1.setCsatScore(5); s1.setNpsScore(10); s1.setComment("Xuất sắc"); courseSurveys.save(s1);
            CourseSurvey s2 = new CourseSurvey(); s2.setEnrollment(e2); s2.setCourse(c); s2.setStudent(stu2); s2.setCsatScore(4); s2.setNpsScore(8); s2.setComment("Khá ổn"); courseSurveys.save(s2);
            CourseSurvey s3 = new CourseSurvey(); s3.setEnrollment(e3); s3.setCourse(c); s3.setStudent(stuArchived); s3.setCsatScore(3); s3.setNpsScore(4); courseSurveys.save(s3);

            // Mistake cache entry: hit_count=5, input=120, output=80 -> saved=1000 tokens
            AiMistakeExplanation me = new AiMistakeExplanation();
            me.setCourse(c);
            me.setQuestion(qLo1);
            me.setSelectedOption(optWrong);
            me.setPromptVersion("v1");
            me.setExplanation("Xem lại khái niệm chính.");
            me.setSource(MistakeExplanationSource.AI_GENERATED);
            me.setHitCount(5L);
            me.setInputTokens(120);
            me.setOutputTokens(80);
            me.setModel("gpt-4o-mini");
            em.persist(me);

            return new Fixture(admin, gv, stu1, c);
        });

        String adminBearer = "Bearer " + jwtTokenService.issueAccessToken(f.admin(), false);
        String gvBearer = "Bearer " + jwtTokenService.issueAccessToken(f.gv(), false);
        String studentBearer = "Bearer " + jwtTokenService.issueAccessToken(f.stu1(), false);

        // Student forbidden
        mvc.perform(get("/api/admin/courses/{courseId}/analytics", f.course().getId()).header("Authorization", studentBearer))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/courses/{courseId}/analytics", f.course().getId()).header("Authorization", studentBearer))
                .andExpect(status().isForbidden());

        // Assigned instructor allowed on alias endpoint
        mvc.perform(get("/api/courses/{courseId}/analytics", f.course().getId()).header("Authorization", gvBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.courseId").value(f.course().getId().toString()));

        // Full analytics verification as ADMIN with live mocked AI FinOps
        finOpsFail = false;
        mvc.perform(get("/api/admin/courses/{courseId}/analytics", f.course().getId()).header("Authorization", adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lessonDropOff", hasSize(2)))
                .andExpect(jsonPath("$.lessonDropOff[0].lessonTitle").value("Lesson A"))
                .andExpect(jsonPath("$.lessonDropOff[0].enrolledCount").value(3))
                .andExpect(jsonPath("$.lessonDropOff[0].startedCount").value(3))
                .andExpect(jsonPath("$.lessonDropOff[0].completedCount").value(2))
                .andExpect(jsonPath("$.lessonDropOff[0].avgWatchedPercent").value(80.0))
                .andExpect(jsonPath("$.lessonDropOff[0].completionRate").value(66.7))
                .andExpect(jsonPath("$.lessonDropOff[0].dropOffRate").value(33.3))
                .andExpect(jsonPath("$.learningGain.pairedStudentCount").value(2))
                .andExpect(jsonPath("$.learningGain.avgPrePercent").value(50.0))
                .andExpect(jsonPath("$.learningGain.avgPostPercent").value(87.5))
                .andExpect(jsonPath("$.learningGain.avgLearningGain").value(37.5))
                .andExpect(jsonPath("$.learningGain.normalizedGain").value(0.75))
                .andExpect(jsonPath("$.learningGain.distribution[2].bucket").value("20–39%"))
                .andExpect(jsonPath("$.learningGain.distribution[2].count").value(1))
                .andExpect(jsonPath("$.learningGain.distribution[3].bucket").value(">= 40%"))
                .andExpect(jsonPath("$.learningGain.distribution[3].count").value(1))
                .andExpect(jsonPath("$.loMasteryMap", hasSize(2)))
                .andExpect(jsonPath("$.loMasteryMap[0].code").value("LO1"))
                .andExpect(jsonPath("$.loMasteryMap[0].correctRate").value(100.0))
                .andExpect(jsonPath("$.loMasteryMap[0].masteryLevel").value("HIGH"))
                .andExpect(jsonPath("$.loMasteryMap[1].code").value("LO2"))
                .andExpect(jsonPath("$.loMasteryMap[1].correctRate").value(50.0))
                .andExpect(jsonPath("$.loMasteryMap[1].masteryLevel").value("LOW"))
                .andExpect(jsonPath("$.csatNps.responseCount").value(3))
                .andExpect(jsonPath("$.csatNps.avgCsat").value(4.0))
                .andExpect(jsonPath("$.csatNps.npsScore").value(0.0))
                .andExpect(jsonPath("$.csatNps.promoters").value(1))
                .andExpect(jsonPath("$.csatNps.passives").value(1))
                .andExpect(jsonPath("$.csatNps.detractors").value(1))
                .andExpect(jsonPath("$.csatNps.recentComments", hasSize(2)))
                .andExpect(jsonPath("$.aiFinOps.totalTurns").value(18))
                .andExpect(jsonPath("$.aiFinOps.estimatedCostUsd").value(0.0425))
                .andExpect(jsonPath("$.aiFinOps.mistakeCacheEntries").value(1))
                .andExpect(jsonPath("$.aiFinOps.mistakeCacheHits").value(5))
                .andExpect(jsonPath("$.aiFinOps.estimatedSavedTokens").value(1000));

        // Graceful zero-fallback when ai-tutor FinOps endpoint returns 503/unreachable
        finOpsFail = true;
        mvc.perform(get("/api/admin/courses/{courseId}/analytics", f.course().getId()).header("Authorization", adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.aiFinOps.totalTurns").value(0))
                .andExpect(jsonPath("$.aiFinOps.estimatedCostUsd").value(0.0))
                .andExpect(jsonPath("$.aiFinOps.mistakeCacheEntries").value(1))
                .andExpect(jsonPath("$.aiFinOps.mistakeCacheHits").value(5))
                .andExpect(jsonPath("$.aiFinOps.estimatedSavedTokens").value(1000));

        // ReportService includes ARCHIVED_STATIC alongside ACTIVE (e2 ACTIVE + e3 ARCHIVED_STATIC = 2 active, e1 COMPLETED = 1)
        var report = reportService.overview();
        var courseRow = report.courses().stream()
                .filter(r -> r.courseId().equals(f.course().getId()))
                .findFirst()
                .orElseThrow();
        assertEquals(2, courseRow.active());
        assertEquals(1, courseRow.completed());
        assertEquals(1, courseRow.withdrawn());
    }
}
