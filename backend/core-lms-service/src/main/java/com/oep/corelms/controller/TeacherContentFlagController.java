package com.oep.corelms.controller;

import com.oep.corelms.dto.flag.ContentFlagResponse;
import com.oep.corelms.dto.flag.CreateContentFlagRequest;
import com.oep.corelms.service.ContentIssueFlagService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/instructors/courses/{courseId}/content-flags")
@RequiredArgsConstructor
public class TeacherContentFlagController {

    private final ContentIssueFlagService flagService;

    @PostMapping
    public ContentFlagResponse create(@AuthenticationPrincipal Jwt jwt,
                                      @PathVariable UUID courseId,
                                      @Valid @RequestBody CreateContentFlagRequest request) {
        return flagService.createFlag(
                courseId,
                UUID.fromString(jwt.getSubject()),
                jwt.getClaimAsString("role"),
                request);
    }

    @GetMapping
    public List<ContentFlagResponse> list(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID courseId) {
        return flagService.listForInstructor(
                courseId,
                UUID.fromString(jwt.getSubject()),
                jwt.getClaimAsString("role"));
    }
}
