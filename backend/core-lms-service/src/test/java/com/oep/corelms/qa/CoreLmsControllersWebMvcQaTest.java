package com.oep.corelms.qa;

import com.oep.corelms.controller.AdminSubjectController;
import com.oep.corelms.controller.AuthController;
import com.oep.corelms.controller.CertificateController;
import com.oep.corelms.controller.PublicController;
import com.oep.corelms.controller.TeacherCourseController;
import com.oep.corelms.dto.admin.SubjectResponse;
import com.oep.corelms.dto.auth.AuthResponse;
import com.oep.corelms.dto.auth.LoginRequest;
import com.oep.corelms.dto.teacher.TeacherDashboardResponse;
import com.oep.corelms.repository.CourseModuleRepository;
import com.oep.corelms.repository.CourseRepository;
import com.oep.corelms.repository.LessonRepository;
import com.oep.corelms.repository.UserRepository;
import com.oep.corelms.security.JwtKeyService;
import com.oep.corelms.security.SecurityConfig;
import com.oep.corelms.service.AdminSubjectService;
import com.oep.corelms.service.AuditLogService;
import com.oep.corelms.service.AuthService;
import com.oep.corelms.service.CacheService;
import com.oep.corelms.service.CertificateService;
import com.oep.corelms.service.EmailVerificationService;
import com.oep.corelms.service.OpenBadgeService;
import com.oep.corelms.service.TeacherCourseService;
import com.oep.corelms.web.GlobalExceptionHandler;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {
        AuthController.class,
        AdminSubjectController.class,
        PublicController.class,
        CertificateController.class,
        TeacherCourseController.class
})
@ContextConfiguration(classes = {
        AuthController.class,
        AdminSubjectController.class,
        PublicController.class,
        CertificateController.class,
        TeacherCourseController.class,
        SecurityConfig.class,
        GlobalExceptionHandler.class
})
class CoreLmsControllersWebMvcQaTest {

    @Autowired
    private MockMvc mvc;

    @MockBean
    private JwtKeyService jwtKeyService;

    @MockBean
    private JwtDecoder jwtDecoder;

    @MockBean
    private AuthService authService;

    @MockBean
    private EmailVerificationService emailVerificationService;

    @MockBean
    private AdminSubjectService adminSubjectService;

    @MockBean
    private AuditLogService auditLogService;

    @MockBean
    private CourseRepository courseRepository;

    @MockBean
    private CourseModuleRepository courseModuleRepository;

    @MockBean
    private LessonRepository lessonRepository;

    @MockBean
    private UserRepository userRepository;

    @MockBean
    private CacheService cacheService;

    @MockBean
    private CertificateService certificateService;

    @MockBean
    private OpenBadgeService openBadgeService;

    @MockBean
    private TeacherCourseService teacherCourseService;

    private static RequestPostProcessor roleJwt(UUID userId, String role) {
        return jwt().jwt(j -> j.subject(userId.toString()).claim("role", role))
                .authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }

    @Test
    @DisplayName("Public endpoints (/api/public/overview, /api/auth/login) permit anonymous access while /api/admin/** enforces 401/403")
    void publicAuthAndAdminRoleSecurityFilterChainIntegration() throws Exception {
        when(cacheService.get(anyString(), any(), any(), any())).thenReturn(
                new PublicController.Overview(new PublicController.Stats(3, 24, 150, 8), List.of()));

        mvc.perform(get("/api/public/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stats.courses").value(3));

        when(authService.login(any(LoginRequest.class), any()))
                .thenReturn(new AuthResponse("acc-jwt", "ref-tok", 900L, "STUDENT", false));

        mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"student@oep.vn\",\"password\":\"StrongPass123!\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").value("acc-jwt"));

        // Unauthenticated -> 401
        mvc.perform(get("/api/admin/subjects"))
                .andExpect(status().isUnauthorized());

        // STUDENT role on /api/admin/** -> 403 Forbidden (BUG-002 from old branch verified FIXED!)
        mvc.perform(get("/api/admin/subjects").with(roleJwt(UUID.randomUUID(), "STUDENT")))
                .andExpect(status().isForbidden());

        // ADMIN role -> 200 OK
        UUID subId = UUID.randomUUID();
        when(adminSubjectService.list()).thenReturn(List.of(
                new SubjectResponse(subId, "Computer Science", "Core CS", true)));
        mvc.perform(get("/api/admin/subjects").with(roleJwt(UUID.randomUUID(), "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("Computer Science"));
    }

    @Test
    @DisplayName("BUG-BE-LMS-03b Fixed: TeacherCourseController rejects STUDENT role with 403 Forbidden and permits INSTRUCTOR with 200 OK")
    void bugBeLms03bStudentTokenRejectedAndInstructorPermitted() throws Exception {
        UUID instructorId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        when(teacherCourseService.listMyCourses(instructorId)).thenReturn(List.of());
        when(teacherCourseService.dashboard(instructorId)).thenReturn(
                new TeacherDashboardResponse(0, 0, List.of()));

        mvc.perform(get("/api/instructors/me/courses").with(roleJwt(studentId, "STUDENT")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/instructors/me/dashboard").with(roleJwt(studentId, "STUDENT")))
                .andExpect(status().isForbidden());

        mvc.perform(get("/api/instructors/me/courses").with(roleJwt(instructorId, "INSTRUCTOR")))
                .andExpect(status().isOk());
        mvc.perform(get("/api/instructors/me/dashboard").with(roleJwt(instructorId, "INSTRUCTOR")))
                .andExpect(status().isOk());
    }
}
