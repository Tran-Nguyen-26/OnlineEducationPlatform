package com.oep.corelms.controller;

import com.oep.corelms.dto.student.UpdateLessonProgressRequest;
import com.oep.corelms.dto.student.ViewUrlResponse;
import com.oep.corelms.service.StudentCourseContentService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class StudentContentController {

    private final StudentCourseContentService contentService;

    @GetMapping("/api/lesson-contents/{contentId}/view-url")
    public ViewUrlResponse viewUrl(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID contentId) {
        return contentService.getContentViewUrl(contentId, UUID.fromString(jwt.getSubject()), jwt.getClaimAsString("role"));
    }

    @GetMapping(value = "/api/lesson-contents/{contentId}/subtitle.vtt", produces = "text/vtt")
    public ResponseEntity<String> subtitle(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID contentId) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("text/vtt; charset=UTF-8"))
                .header("Cache-Control", "private, no-store")
                .body(contentService.getSubtitleVtt(contentId, UUID.fromString(jwt.getSubject()),
                        jwt.getClaimAsString("role")));
    }

    @PatchMapping("/api/lessons/{lessonId}/progress")
    public ResponseEntity<Void> updateProgress(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID lessonId,
                                                @Valid @RequestBody UpdateLessonProgressRequest request) {
        contentService.updateLessonProgress(lessonId, UUID.fromString(jwt.getSubject()), request.status());
        return ResponseEntity.noContent().build();
    }

    public record VideoProgressRequest(
            @jakarta.validation.constraints.NotNull
            @jakarta.validation.constraints.Min(0)
            @jakarta.validation.constraints.Max(100)
            Integer percent) {}

    @PatchMapping("/api/lessons/{lessonId}/video-progress")
    public ResponseEntity<Void> videoProgress(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID lessonId,
                                               @Valid @RequestBody VideoProgressRequest body) {
        contentService.reportVideoProgress(lessonId, UUID.fromString(jwt.getSubject()), body.percent());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/api/lessons/{lessonId}/doc-read")
    public ResponseEntity<Void> markDocRead(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID lessonId) {
        contentService.markDocRead(lessonId, UUID.fromString(jwt.getSubject()));
        return ResponseEntity.noContent().build();
    }
}
