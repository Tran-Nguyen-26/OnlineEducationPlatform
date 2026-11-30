package com.oep.corelms.controller;

import com.oep.corelms.config.SecurityConfig;
import com.oep.corelms.dto.admin.AdminUserDetailResponse;
import com.oep.corelms.dto.admin.AdminUserItemResponse;
import com.oep.corelms.dto.admin.AdminUserStatsResponse;
import com.oep.corelms.dto.auth.AuthResponse;
import com.oep.corelms.dto.auth.ForgotPasswordResponse;
import com.oep.corelms.dto.auth.ForgotPasswordVerifyOtpResponse;
import com.oep.corelms.dto.instructor.InstructorApplicationResponse;
import com.oep.corelms.dto.instructor.InstructorApplicationStatsResponse;
import com.oep.corelms.dto.notification.NotificationResponse;
import com.oep.corelms.dto.quiz.QuizDtos;
import com.oep.corelms.exception.GlobalExceptionHandler;
import com.oep.corelms.service.AdminUserService;
import com.oep.corelms.service.AuthService;
import com.oep.corelms.service.ForgotPasswordService;
import com.oep.corelms.service.InstructorApplicationService;
import com.oep.corelms.service.JwtService;
import com.oep.corelms.service.NotificationService;
import com.oep.corelms.service.QuizManagementService;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.enums.AccountStatus;
import com.oep.coremodel.enums.InstructorApplicationStatus;
import com.oep.coremodel.enums.UserRole;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.domain.PageImpl;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest({
        AuthController.class,
        AdminUserController.class,
        AdminInstructorApplicationController.class,
        AdminQuizController.class,
        NotificationController.class
})
@ContextConfiguration(classes = {
        AuthController.class,
        AdminUserController.class,
        AdminInstructorApplicationController.class,
        AdminQuizController.class,
        NotificationController.class,
        SecurityConfig.class,
        JwtService.class,
        GlobalExceptionHandler.class
})
class AuthAndAdminApiIntegrationTest {

    @Autowired private MockMvc mvc;
    @Autowired private JwtService jwtService;

    @MockBean private AuthService authService;
    @MockBean private ForgotPasswordService forgotPasswordService;
    @MockBean private InstructorApplicationService instructorApplicationService;
    @MockBean private AdminUserService adminUserService;
    @MockBean private QuizManagementService quizManagementService;
    @MockBean private NotificationService notificationService;

    private String bearerFor(UUID id, UserRole role) {
        User u = new User();
        u.setId(id);
        u.setEmail(role.name().toLowerCase() + "@vnu.edu.vn");
        u.setRole(role);
        u.setAccountStatus(AccountStatus.ACTIVE);
        return "Bearer " + jwtService.generateAccessToken(u);
    }

    @Test
    void authEndpoints_coverRegisterLoginRefreshLogoutChangePwdForgotPwdAndJwks() throws Exception {
        UUID uid = UUID.randomUUID();
        AuthResponse sampleAuth = AuthResponse.of("acc", "ref", 3600L,
                new AuthResponse.UserSummary(uid, "s@vnu.edu.vn", "Student", UserRole.STUDENT, false));

        when(authService.register(any(), any())).thenReturn(sampleAuth);
        mvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"s@vnu.edu.vn\",\"password\":\"StrongPass@1\",\"fullName\":\"Student One\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.accessToken").value("acc"));

        // Bean validation 400
        mvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"bad\",\"password\":\"123\",\"fullName\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));

        InstructorApplicationResponse appResp = new InstructorApplicationResponse(
                UUID.randomUUID(), "t@vnu.edu.vn", "Teacher", "0912345678",
                "VNU", "Dr", "CS", 5, "Bio", "Mot", InstructorApplicationStatus.PENDING,
                Instant.now(), null, null, null);
        when(instructorApplicationService.submitApplication(any())).thenReturn(appResp);
        mvc.perform(post("/api/auth/register-instructor")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"t@vnu.edu.vn\",\"fullName\":\"Teacher\",\"phone\":\"0912345678\",\"yearsOfExperience\":5}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true));

        when(authService.login(any(), any())).thenReturn(sampleAuth);
        mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"s@vnu.edu.vn\",\"password\":\"StrongPass@1\"}"))
                .andExpect(status().isOk());

        when(authService.refreshToken(any(), any())).thenReturn(sampleAuth);
        mvc.perform(post("/api/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"raw-ref-token\"}"))
                .andExpect(status().isOk());

        mvc.perform(post("/api/auth/logout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"raw-ref-token\"}"))
                .andExpect(status().isOk());

        // Protected change-password endpoint: 401 without token, 200 with real RS256 token
        mvc.perform(post("/api/auth/change-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"oldPassword\":\"OldPass@123\",\"newPassword\":\"NewPass@123\"}"))
                .andExpect(status().isUnauthorized());

        mvc.perform(post("/api/auth/change-password")
                        .header("Authorization", bearerFor(uid, UserRole.STUDENT))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"oldPassword\":\"OldPass@123\",\"newPassword\":\"NewPass@123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Password changed successfully"));
        verify(authService).changePassword(eq(uid), any());

        // Forgot password 3 steps + JWKS
        when(forgotPasswordService.forgotPassword(any()))
                .thenReturn(new ForgotPasswordResponse("Sent", "s***@vnu.edu.vn", 60, 300));
        mvc.perform(post("/api/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"s@vnu.edu.vn\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cooldownSeconds").value(60));

        when(forgotPasswordService.verifyForgotPasswordOtp(any()))
                .thenReturn(new ForgotPasswordVerifyOtpResponse("rst-token", 600, "Verified"));
        mvc.perform(post("/api/auth/forgot-password/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"s@vnu.edu.vn\",\"otpCode\":\"123456\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resetToken").value("rst-token"));

        mvc.perform(post("/api/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"resetToken\":\"rst-token\",\"newPassword\":\"NewPass@123\",\"confirmPassword\":\"NewPass@123\"}"))
                .andExpect(status().isOk());

        mvc.perform(get("/.well-known/jwks.json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.keys").isArray());
    }

    @Test
    void adminAndNotificationEndpoints_enforceRealJwtAuthenticationAndCoverAllRoutes() throws Exception {
        UUID adminId = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();
        String adminBearer = bearerFor(adminId, UserRole.ADMIN);

        // Admin Users
        when(adminUserService.getUsers(any(), any(), any(), any()))
                .thenReturn(new PageImpl<>(List.of(new AdminUserItemResponse(
                        targetId, "User A", "a@vnu.edu.vn", UserRole.STUDENT, AccountStatus.ACTIVE, Instant.now(), null, null, null))));
        mvc.perform(get("/api/admin/users?role=STUDENT&status=ACTIVE&search=user")
                        .header("Authorization", adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].email").value("a@vnu.edu.vn"));

        when(adminUserService.getUserStats()).thenReturn(new AdminUserStatsResponse(10, 8, 2));
        mvc.perform(get("/api/admin/users/stats").header("Authorization", adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalUsers").value(10));

        AdminUserDetailResponse detail = new AdminUserDetailResponse(
                targetId, "User A", "a@vnu.edu.vn", UserRole.STUDENT, AccountStatus.LOCKED,
                null, null, null, null, null, Instant.now(), Instant.now());
        when(adminUserService.getUserDetail(targetId)).thenReturn(detail);
        mvc.perform(get("/api/admin/users/" + targetId).header("Authorization", adminBearer))
                .andExpect(status().isOk());

        when(adminUserService.updateUserStatus(eq(targetId), eq(AccountStatus.LOCKED), eq("Policy"), eq(adminId)))
                .thenReturn(detail);
        mvc.perform(patch("/api/admin/users/" + targetId + "/status")
                        .header("Authorization", adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"LOCKED\",\"reason\":\"Policy\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        // Admin Instructor Applications
        UUID appId = UUID.randomUUID();
        InstructorApplicationResponse appDto = new InstructorApplicationResponse(
                appId, "inst@vnu.edu.vn", "Dr. B", null, null, null, null, 3, null, null,
                InstructorApplicationStatus.PENDING, Instant.now(), null, null, null);
        when(instructorApplicationService.getApplications(any(), any(), any()))
                .thenReturn(new PageImpl<>(List.of(appDto)));
        mvc.perform(get("/api/admin/instructor-applications?status=PENDING").header("Authorization", adminBearer))
                .andExpect(status().isOk());

        when(instructorApplicationService.getApplicationStats())
                .thenReturn(new InstructorApplicationStatsResponse(5, 2, 2, 1));
        mvc.perform(get("/api/admin/instructor-applications/stats").header("Authorization", adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pending").value(2));

        when(instructorApplicationService.getApplicationDetail(appId)).thenReturn(appDto);
        mvc.perform(get("/api/admin/instructor-applications/" + appId).header("Authorization", adminBearer))
                .andExpect(status().isOk());

        when(instructorApplicationService.approveApplication(appId, adminId))
                .thenReturn(Map.of("applicationId", appId, "status", "APPROVED"));
        mvc.perform(post("/api/admin/instructor-applications/" + appId + "/approve")
                        .header("Authorization", adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        when(instructorApplicationService.rejectApplication(eq(appId), eq(adminId), any()))
                .thenReturn(appDto);
        mvc.perform(post("/api/admin/instructor-applications/" + appId + "/reject")
                        .header("Authorization", adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rejectionReason\":\"Chua dap ung yeu cau chuyen mon\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        // Admin Quizzes
        when(quizManagementService.adminListAllQuizzes(adminId, null, 1, 20))
                .thenReturn(new QuizDtos.AdminQuizPage(List.of(), new QuizDtos.PageInfo(1, 20, 0, false)));
        mvc.perform(get("/api/v1/admin/quizzes").header("Authorization", adminBearer))
                .andExpect(status().isOk());

        // Notifications
        UUID studentId = UUID.randomUUID();
        UUID notifId = UUID.randomUUID();
        String studentBearer = bearerFor(studentId, UserRole.STUDENT);
        NotificationResponse notifResp = new NotificationResponse(
                notifId, "QUIZ_PUBLISHED", "New quiz", "Msg", "QUIZ", UUID.randomUUID(),
                "/assessment", "{}", false, null, Instant.now());

        when(notificationService.listNotifications(studentId, true, 0, 20))
                .thenReturn(new PageImpl<>(List.of(notifResp)));
        mvc.perform(get("/api/notifications?unreadOnly=true").header("Authorization", studentBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].title").value("New quiz"));

        when(notificationService.countUnread(studentId)).thenReturn(3L);
        mvc.perform(get("/api/notifications/unread-count").header("Authorization", studentBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadCount").value(3));

        when(notificationService.markAsRead(notifId, studentId)).thenReturn(notifResp);
        mvc.perform(patch("/api/notifications/" + notifId + "/read").header("Authorization", studentBearer))
                .andExpect(status().isOk());

        when(notificationService.markAllAsRead(studentId)).thenReturn(3);
        mvc.perform(post("/api/notifications/read-all").header("Authorization", studentBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.markedCount").value(3));
    }
}
