package com.oep.corelms.controller;

import com.oep.corelms.dto.auth.AuthResponse;
import com.oep.corelms.dto.auth.ChangePasswordRequest;
import com.oep.corelms.dto.auth.DormantOtpRequest;
import com.oep.corelms.dto.auth.DormantReactivateRequest;
import com.oep.corelms.dto.auth.ForgotPasswordRequest;
import com.oep.corelms.dto.auth.LoginRequest;
import com.oep.corelms.dto.auth.MeResponse;
import com.oep.corelms.dto.auth.RefreshRequest;
import com.oep.corelms.dto.auth.RegisterRequest;
import com.oep.corelms.dto.auth.RegisterResponse;
import com.oep.corelms.dto.auth.ResetPasswordRequest;
import com.oep.corelms.dto.auth.ResendVerificationRequest;
import com.oep.corelms.dto.auth.VerifyEmailRequest;
import com.oep.corelms.service.AuthService;
import com.oep.corelms.service.AuthService.ClientContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @PostMapping("/register")
    public RegisterResponse register(@Valid @RequestBody RegisterRequest request) {
        return authService.register(request);
    }

    @PostMapping("/verify-email")
    public AuthResponse verifyEmail(@Valid @RequestBody VerifyEmailRequest request, HttpServletRequest httpReq) {
        return authService.verifyEmail(request, clientContext(httpReq, null));
    }

    @PostMapping("/resend-verification")
    public ResponseEntity<Void> resendVerification(@Valid @RequestBody ResendVerificationRequest request) {
        authService.resendVerification(request.email());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/dormant/request-otp")
    public ResponseEntity<Void> requestDormantOtp(@Valid @RequestBody DormantOtpRequest request) {
        authService.requestDormantOtp(request.email());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/dormant/reactivate")
    public AuthResponse reactivateDormant(@Valid @RequestBody DormantReactivateRequest request, HttpServletRequest httpReq) {
        return authService.reactivateDormant(request, clientContext(httpReq, null));
    }

    @PostMapping("/login")
    public AuthResponse login(@Valid @RequestBody LoginRequest request, HttpServletRequest httpReq) {
        return authService.login(request, clientContext(httpReq, request.deviceId()));
    }

    @PostMapping("/refresh")
    public AuthResponse refresh(@Valid @RequestBody RefreshRequest request, HttpServletRequest httpReq) {
        return authService.refresh(request.refreshToken(), clientContext(httpReq, null));
    }

    private static ClientContext clientContext(HttpServletRequest req, String bodyDeviceId) {
        String headerDeviceId = req.getHeader("X-Device-Id");
        String deviceId = (bodyDeviceId != null && !bodyDeviceId.isBlank()) ? bodyDeviceId : headerDeviceId;
        String ua = req.getHeader("User-Agent");
        String deviceInfo = req.getHeader("X-Device-Info");
        if (deviceInfo == null || deviceInfo.isBlank()) {
            deviceInfo = ua;
        }
        String xff = req.getHeader("X-Forwarded-For");
        String ip = (xff != null && !xff.isBlank()) ? xff.split(",")[0].trim() : req.getRemoteAddr();
        return new ClientContext(deviceId, deviceInfo, ip, ua);
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody RefreshRequest request) {
        authService.logout(UUID.fromString(jwt.getSubject()), request.refreshToken());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/change-password")
    public AuthResponse changePassword(@AuthenticationPrincipal Jwt jwt,
                                        @Valid @RequestBody ChangePasswordRequest request) {
        return authService.changePassword(UUID.fromString(jwt.getSubject()), request);
    }

    @GetMapping("/me")
    public MeResponse me(@AuthenticationPrincipal Jwt jwt) {
        return authService.me(UUID.fromString(jwt.getSubject()));
    }

    @PostMapping("/forgot-password")
    public ResponseEntity<Void> forgotPassword(@Valid @RequestBody ForgotPasswordRequest request) {
        authService.forgotPassword(request.email());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/reset-password")
    public ResponseEntity<Void> resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
        authService.resetPassword(request.token(), request.newPassword());
        return ResponseEntity.noContent().build();
    }
}
