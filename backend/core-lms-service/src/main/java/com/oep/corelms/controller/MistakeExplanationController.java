package com.oep.corelms.controller;

import com.oep.corelms.service.MistakeExplanationService;
import com.oep.corelms.service.MistakeExplanationService.ExplainMistakeRequest;
import com.oep.corelms.service.MistakeExplanationService.MistakeExplainResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/courses/{courseId}/mistakes")
@RequiredArgsConstructor
public class MistakeExplanationController {

    private final MistakeExplanationService mistakeService;

    @PostMapping("/explain")
    public MistakeExplainResponse explain(@AuthenticationPrincipal Jwt jwt,
                                          @PathVariable UUID courseId,
                                          @Valid @RequestBody ExplainMistakeRequest request) {
        UUID userId = UUID.fromString(jwt.getSubject());
        String role = jwt.getClaimAsString("role");
        return mistakeService.explain(userId, role, courseId, request);
    }
}
