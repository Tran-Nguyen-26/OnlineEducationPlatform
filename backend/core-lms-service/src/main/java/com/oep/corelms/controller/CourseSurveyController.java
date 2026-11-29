package com.oep.corelms.controller;

import com.oep.corelms.dto.student.CourseSurveyDtos.CourseSurveyMeResponse;
import com.oep.corelms.dto.student.CourseSurveyDtos.CourseSurveyRequest;
import com.oep.corelms.dto.student.CourseSurveyDtos.CourseSurveySubmitResponse;
import com.oep.corelms.service.CourseSurveyService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class CourseSurveyController {

    private final CourseSurveyService surveyService;

    @GetMapping("/api/courses/{courseId}/survey/me")
    public CourseSurveyMeResponse mySurvey(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID courseId) {
        return surveyService.getMySurvey(courseId, UUID.fromString(jwt.getSubject()));
    }

    @PostMapping("/api/courses/{courseId}/survey")
    public CourseSurveySubmitResponse submit(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID courseId,
            @Valid @RequestBody CourseSurveyRequest request) {
        return surveyService.submit(courseId, UUID.fromString(jwt.getSubject()), request);
    }
}
