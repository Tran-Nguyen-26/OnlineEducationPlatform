package com.oep.corelms.controller;

import com.oep.corelms.service.AiTutorMistakeReviewService;
import com.oep.corelms.service.AiTutorProxyService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Student-facing entry point; the browser supplies IDs, never quiz answer content. */
@RestController
@RequestMapping("/api/courses/{courseId}/ai/attempts")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "oep.ai-tutor", name = "enabled", havingValue = "true")
public class AiTutorMistakeController {
    private final AiTutorMistakeReviewService reviews;
    private final AiTutorProxyService proxy;

    @PostMapping("/{attemptId}/questions/{questionId}/review")
    public ResponseEntity<byte[]> review(@AuthenticationPrincipal Jwt jwt,
                                         @PathVariable UUID courseId,
                                         @PathVariable UUID attemptId,
                                         @PathVariable UUID questionId,
                                         @RequestHeader(value = "X-Request-Id", required = false) String requestId) {
        UUID studentId = UUID.fromString(jwt.getSubject());
        UUID traceId = requestId == null ? UUID.randomUUID() : UUID.fromString(requestId);
        var verified = reviews.releasedWrongChoice(studentId, courseId, attemptId, questionId);
        return proxy.reviewMistake(studentId, jwt.getClaimAsString("role"), courseId,
                traceId, verified);
    }
}
