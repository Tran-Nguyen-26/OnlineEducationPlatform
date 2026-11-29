package com.oep.corelms.controller;

import com.oep.corelms.service.AuditLogService;
import com.oep.corelms.service.MistakeExplanationService;
import com.oep.corelms.service.MistakeExplanationService.AdminUpdateMistakeRequest;
import com.oep.corelms.service.MistakeExplanationService.AdminUpsertMistakeRequest;
import com.oep.corelms.service.MistakeExplanationService.MistakeCacheEntryDto;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/admin/courses/{courseId}/mistake-cache")
@RequiredArgsConstructor
public class AdminMistakeCacheController {

    private final MistakeExplanationService mistakeService;
    private final AuditLogService auditLogService;

    @GetMapping
    public List<MistakeCacheEntryDto> list(@PathVariable UUID courseId) {
        return mistakeService.listForCourse(courseId);
    }

    @PostMapping
    @Transactional
    public MistakeCacheEntryDto upsert(@AuthenticationPrincipal Jwt jwt,
                                       @PathVariable UUID courseId,
                                       @Valid @RequestBody AdminUpsertMistakeRequest request) {
        MistakeCacheEntryDto entry = mistakeService.adminUpsert(courseId, request);
        auditLogService.record(UUID.fromString(jwt.getSubject()), "UPSERT_MISTAKE_CACHE",
                "AI_MISTAKE_EXPLANATION", entry.id(),
                Map.of("courseId", courseId.toString(), "questionId", entry.questionId().toString()));
        return entry;
    }

    @PutMapping("/{id}")
    @Transactional
    public MistakeCacheEntryDto update(@AuthenticationPrincipal Jwt jwt,
                                       @PathVariable UUID courseId,
                                       @PathVariable UUID id,
                                       @Valid @RequestBody AdminUpdateMistakeRequest request) {
        MistakeCacheEntryDto entry = mistakeService.adminUpdate(courseId, id, request);
        auditLogService.record(UUID.fromString(jwt.getSubject()), "UPDATE_MISTAKE_CACHE",
                "AI_MISTAKE_EXPLANATION", entry.id(),
                Map.of("courseId", courseId.toString()));
        return entry;
    }

    @DeleteMapping("/{id}")
    @Transactional
    public ResponseEntity<Void> delete(@AuthenticationPrincipal Jwt jwt,
                                       @PathVariable UUID courseId,
                                       @PathVariable UUID id) {
        mistakeService.adminDelete(courseId, id);
        auditLogService.record(UUID.fromString(jwt.getSubject()), "DELETE_MISTAKE_CACHE",
                "AI_MISTAKE_EXPLANATION", id,
                Map.of("courseId", courseId.toString()));
        return ResponseEntity.noContent().build();
    }
}
