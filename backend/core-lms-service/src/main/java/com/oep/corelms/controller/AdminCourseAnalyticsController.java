package com.oep.corelms.controller;

import com.oep.corelms.dto.admin.CourseAnalyticsResponse;
import com.oep.corelms.service.CourseAnalyticsService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class AdminCourseAnalyticsController {

    private final CourseAnalyticsService analyticsService;

    @GetMapping({"/api/admin/courses/{courseId}/analytics", "/api/courses/{courseId}/analytics"})
    public CourseAnalyticsResponse getCourseAnalytics(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID courseId) {
        return analyticsService.getCourseAnalytics(
                courseId,
                UUID.fromString(jwt.getSubject()),
                jwt.getClaimAsString("role"));
    }
}
