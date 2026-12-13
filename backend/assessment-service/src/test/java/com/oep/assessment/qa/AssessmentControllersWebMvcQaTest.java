package com.oep.assessment.qa;

import com.oep.assessment.controller.*;
import com.oep.assessment.dto.*;
import com.oep.assessment.repository.*;
import com.oep.assessment.security.SecurityConfig;
import com.oep.assessment.service.*;
import com.oep.assessment.web.GlobalExceptionHandler;
import com.oep.coremodel.entity.assignment.Assignment;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.course.Subject;
import com.oep.coremodel.enums.AssignmentStatus;
import com.oep.coremodel.enums.QuizAttemptStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = {
        QuizAttemptController.class,
        QuizGradingController.class,
        AssignmentSubmissionController.class,
        TeacherGradingController.class,
        AppealController.class,
        GradebookController.class,
        AssignmentRubricReadController.class
})
@org.springframework.test.context.ContextConfiguration(classes = {
        QuizAttemptController.class,
        QuizGradingController.class,
        AssignmentSubmissionController.class,
        TeacherGradingController.class,
        AppealController.class,
        GradebookController.class,
        AssignmentRubricReadController.class,
        SecurityConfig.class,
        GlobalExceptionHandler.class
})
class AssessmentControllersWebMvcQaTest {

    @Autowired
    private MockMvc mvc;

    @MockBean
    private JwtDecoder jwtDecoder;

    @MockBean
    private QuizAttemptService quizAttemptService;

    @MockBean
    private QuizGradingService quizGradingService;

    @MockBean
    private AssignmentSubmissionService assignmentSubmissionService;

    @MockBean
    private TeacherGradingService teacherGradingService;

    @MockBean
    private AppealService appealService;

    @MockBean
    private GradebookService gradebookService;

    @MockBean
    private AssignmentRepository assignmentRepository;

    @MockBean
    private AssignmentRubricCriterionRepository rubricCriterionRepository;

    @MockBean
    private CourseInstructorRepository courseInstructorRepository;

    @MockBean
    private EnrollmentRepository enrollmentRepository;

    @MockBean
    private GradeAppealRepository gradeAppealRepository;

    private static RequestPostProcessor roleJwt(UUID userId, String role) {
        return jwt().jwt(j -> j.subject(userId.toString()).claim("role", role))
                .authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }

    @Test
    void unauthenticatedRequestsAreRejectedWith401() throws Exception {
        mvc.perform(get("/api/quizzes").param("courseId", UUID.randomUUID().toString()))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/appeals"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void preAuthorizeEnforces403ForStudentOnStaffEndpoints() throws Exception {
        UUID studentId = UUID.randomUUID();
        UUID id = UUID.randomUUID();

        mvc.perform(get("/api/attempts/pending-essays").with(roleJwt(studentId, "STUDENT")))
                .andExpect(status().isForbidden());

        mvc.perform(post("/api/attempts/answers/" + id + "/grade")
                        .with(roleJwt(studentId, "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"score\":5,\"feedback\":\"ok\"}"))
                .andExpect(status().isForbidden());

        mvc.perform(patch("/api/attempts/" + id + "/score")
                        .with(roleJwt(studentId, "ADMIN")) // ADMIN is NOT INSTRUCTOR!
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"finalScore\":9,\"reason\":\"override\"}"))
                .andExpect(status().isForbidden());

        mvc.perform(post("/api/submissions/" + id + "/claim").with(roleJwt(studentId, "STUDENT")))
                .andExpect(status().isForbidden());

        mvc.perform(post("/api/submissions/" + id + "/grade")
                        .with(roleJwt(studentId, "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"score\":80,\"version\":1}"))
                .andExpect(status().isForbidden());

        mvc.perform(get("/api/appeals").with(roleJwt(studentId, "STUDENT")))
                .andExpect(status().isForbidden());

        mvc.perform(get("/api/gradebook/pending-grading").with(roleJwt(studentId, "STUDENT")))
                .andExpect(status().isForbidden());
    }

    @Test
    void quizAttemptAndQuizGradingControllersHandleAuthorizedFlows() throws Exception {
        UUID studentId = UUID.randomUUID();
        UUID instructorId = UUID.randomUUID();
        UUID courseId = UUID.randomUUID();
        UUID quizId = UUID.randomUUID();
        UUID attemptId = UUID.randomUUID();

        when(quizAttemptService.listForCourse(courseId, studentId)).thenReturn(List.of());
        mvc.perform(get("/api/quizzes").param("courseId", courseId.toString()).with(roleJwt(studentId, "STUDENT")))
                .andExpect(status().isOk());

        when(quizAttemptService.startAttempt(eq(quizId), eq(studentId), eq("dev-A"), eq(true), eq("203.0.113.9"), any()))
                .thenReturn(new StartAttemptResponse(attemptId, 1, Instant.now(), 600, 600, List.of()));
        mvc.perform(post("/api/quizzes/" + quizId + "/attempts")
                        .header("X-Device-Id", "dev-A")
                        .header("X-Forwarded-For", "203.0.113.9, 10.0.0.1")
                        .param("confirmHandover", "true")
                        .with(roleJwt(studentId, "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attemptId").value(attemptId.toString()));

        // Sync submit -> 200 OK; queued MASS_EXAM submit -> 202 Accepted
        when(quizAttemptService.submitAttempt(eq(attemptId), eq(studentId), any()))
                .thenReturn(new AttemptResultResponse(attemptId, 1, QuizAttemptStatus.QUEUED, Instant.now(), null, List.of(), 0, true, null));
        mvc.perform(post("/api/attempts/" + attemptId + "/submit")
                        .with(roleJwt(studentId, "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"answers\":[]}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.queued").value(true));

        when(quizAttemptService.syncDraft(eq(attemptId), eq(studentId), any()))
                .thenReturn(new SyncDraftResponse(attemptId, 2, Instant.now()));
        mvc.perform(put("/api/attempts/" + attemptId + "/draft")
                        .with(roleJwt(studentId, "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"answers\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.syncedCount").value(2));

        when(quizAttemptService.getAttemptStatus(attemptId, studentId))
                .thenReturn(new AttemptStatusResponse(attemptId, QuizAttemptStatus.QUEUED, null));
        mvc.perform(get("/api/attempts/" + attemptId + "/status").with(roleJwt(studentId, "STUDENT")))
                .andExpect(status().isOk());

        when(quizAttemptService.review(attemptId, studentId))
                .thenReturn(new AttemptReviewResponse(attemptId, 1, List.of(), List.of()));
        mvc.perform(get("/api/attempts/" + attemptId + "/review").with(roleJwt(studentId, "STUDENT")))
                .andExpect(status().isOk());

        // QuizGradingController authorized instructor
        mvc.perform(get("/api/attempts/pending-essays").with(roleJwt(instructorId, "INSTRUCTOR")))
                .andExpect(status().isOk());
        mvc.perform(post("/api/attempts/answers/" + UUID.randomUUID() + "/grade")
                        .with(roleJwt(instructorId, "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"score\":5.0,\"feedback\":\"Nice\"}"))
                .andExpect(status().isNoContent());
        mvc.perform(patch("/api/attempts/" + attemptId + "/score")
                        .with(roleJwt(instructorId, "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"finalScore\":8.5,\"reason\":\"Regrade\"}"))
                .andExpect(status().isNoContent());
    }

    @Test
    void submissionTeacherGradingAppealGradebookAndRubricControllersWork() throws Exception {
        UUID studentId = UUID.randomUUID();
        UUID instructorId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UUID assignmentId = UUID.randomUUID();
        UUID subId = UUID.randomUUID();
        UUID courseId = UUID.randomUUID();

        // AssignmentSubmissionController: 204 when no submission yet
        when(assignmentSubmissionService.getMySubmission(assignmentId, studentId)).thenReturn(Optional.empty());
        mvc.perform(get("/api/assignments/" + assignmentId + "/my-submission").with(roleJwt(studentId, "STUDENT")))
                .andExpect(status().isNoContent());

        when(assignmentSubmissionService.submitText(assignmentId, studentId, "Hello"))
                .thenReturn(new MySubmissionResponse(subId, "Hello", 1, AssignmentStatus.SUBMITTED, Instant.now(), false, List.of(), null, null, null, null, null, null, List.of()));
        mvc.perform(post("/api/assignments/" + assignmentId + "/submissions")
                        .with(roleJwt(studentId, "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"textContent\":\"Hello\"}"))
                .andExpect(status().isOk());

        // TeacherGradingController
        UUID lockTok = UUID.randomUUID();
        when(teacherGradingService.claim(subId, instructorId, "INSTRUCTOR"))
                .thenReturn(new ClaimSubmissionResponse(subId, instructorId, Instant.now(), Instant.now().plusSeconds(1800), lockTok, 1L));
        mvc.perform(post("/api/submissions/" + subId + "/claim").with(roleJwt(instructorId, "INSTRUCTOR")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lockToken").value(lockTok.toString()));

        mvc.perform(post("/api/submissions/" + subId + "/claim/heartbeat")
                        .with(roleJwt(instructorId, "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lockToken\":\"" + lockTok + "\"}"))
                .andExpect(status().isOk());

        mvc.perform(post("/api/submissions/" + subId + "/claim/release")
                        .with(roleJwt(instructorId, "INSTRUCTOR")))
                .andExpect(status().isOk());

        // AppealController + GradebookController + AssignmentRubricReadController
        mvc.perform(post("/api/appeals")
                        .with(roleJwt(studentId, "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetType\":\"ASSIGNMENT_SUBMISSION\",\"targetId\":\"" + subId + "\",\"reason\":\"Please review\"}"))
                .andExpect(status().isOk());

        mvc.perform(get("/api/appeals").with(roleJwt(adminId, "ADMIN")))
                .andExpect(status().isOk());

        mvc.perform(get("/api/gradebook/pending-grading").with(roleJwt(instructorId, "INSTRUCTOR")))
                .andExpect(status().isOk());

        Subject subj = new Subject();
        subj.setId(UUID.randomUUID());
        Course c = new Course();
        c.setId(courseId);
        c.setSubject(subj);
        Assignment a = new Assignment();
        a.setId(assignmentId);
        a.setCourse(c);
        when(assignmentRepository.findById(assignmentId)).thenReturn(Optional.of(a));
        when(rubricCriterionRepository.findByAssignment_IdOrderByPositionAsc(assignmentId)).thenReturn(List.of());

        mvc.perform(get("/api/assignments/" + assignmentId + "/rubric").with(roleJwt(adminId, "ADMIN")))
                .andExpect(status().isOk());
    }
}
