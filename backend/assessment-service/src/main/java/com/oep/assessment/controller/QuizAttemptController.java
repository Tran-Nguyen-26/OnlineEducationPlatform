package com.oep.assessment.controller;

import com.oep.assessment.dto.AttemptResultResponse;
import com.oep.assessment.dto.AttemptStatusResponse;
import com.oep.assessment.dto.AttemptSummaryResponse;
import com.oep.assessment.dto.StartAttemptResponse;
import com.oep.assessment.dto.StudentQuizResponse;
import com.oep.assessment.dto.SubmitAttemptRequest;
import com.oep.assessment.dto.SyncDraftRequest;
import com.oep.assessment.dto.SyncDraftResponse;
import com.oep.assessment.service.QuizAttemptService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class QuizAttemptController {

    private final QuizAttemptService quizAttemptService;

    @GetMapping("/api/quizzes")
    public List<StudentQuizResponse> listForCourse(@AuthenticationPrincipal Jwt jwt, @RequestParam UUID courseId) {
        return quizAttemptService.listForCourse(courseId, UUID.fromString(jwt.getSubject()));
    }

    @GetMapping("/api/quizzes/{quizId}/attempts")
    public List<AttemptSummaryResponse> myAttempts(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID quizId) {
        return quizAttemptService.listMyAttempts(quizId, UUID.fromString(jwt.getSubject()));
    }

    @PostMapping("/api/quizzes/{quizId}/attempts")
    public StartAttemptResponse start(@AuthenticationPrincipal Jwt jwt,
                                      @PathVariable UUID quizId,
                                      @RequestHeader(value = "X-Device-Id", required = false) String deviceId,
                                      @RequestParam(defaultValue = "false") boolean confirmHandover,
                                      jakarta.servlet.http.HttpServletRequest httpReq) {
        String xff = httpReq.getHeader("X-Forwarded-For");
        String ip = (xff != null && !xff.isBlank()) ? xff.split(",")[0].trim() : httpReq.getRemoteAddr();
        return quizAttemptService.startAttempt(
                quizId,
                UUID.fromString(jwt.getSubject()),
                deviceId,
                confirmHandover,
                ip,
                httpReq.getHeader("User-Agent"));
    }

    @PutMapping("/api/attempts/{attemptId}/draft")
    public SyncDraftResponse syncDraft(@AuthenticationPrincipal Jwt jwt,
                                       @PathVariable UUID attemptId,
                                       @Valid @RequestBody SyncDraftRequest request) {
        return quizAttemptService.syncDraft(attemptId, UUID.fromString(jwt.getSubject()), request);
    }

    @PostMapping("/api/attempts/{attemptId}/submit")
    public ResponseEntity<AttemptResultResponse> submit(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID attemptId,
                                                        @Valid @RequestBody SubmitAttemptRequest request) {
        AttemptResultResponse result = quizAttemptService.submitAttempt(attemptId, UUID.fromString(jwt.getSubject()), request);
        return Boolean.TRUE.equals(result.queued())
                ? ResponseEntity.accepted().body(result)
                : ResponseEntity.ok(result);
    }

    @GetMapping("/api/attempts/{attemptId}/status")
    public AttemptStatusResponse status(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID attemptId) {
        return quizAttemptService.getAttemptStatus(attemptId, UUID.fromString(jwt.getSubject()));
    }

    @org.springframework.web.bind.annotation.GetMapping("/api/attempts/{attemptId}/review")
    public com.oep.assessment.dto.AttemptReviewResponse review(@org.springframework.security.core.annotation.AuthenticationPrincipal org.springframework.security.oauth2.jwt.Jwt jwt,
                                                                @org.springframework.web.bind.annotation.PathVariable java.util.UUID attemptId) {
        return quizAttemptService.review(attemptId, java.util.UUID.fromString(jwt.getSubject()));
    }
}
