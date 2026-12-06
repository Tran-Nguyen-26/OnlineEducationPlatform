package com.oep.corelms.controller;

import com.oep.corelms.dto.admin.CreateLearningOutcomeRequest;
import com.oep.corelms.dto.admin.LearningOutcomeResponse;
import com.oep.corelms.dto.admin.ReorderRequest;
import com.oep.corelms.dto.admin.UpdateLearningOutcomeRequest;
import com.oep.corelms.service.AdminLearningOutcomeService;
import com.oep.corelms.service.AuditLogService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/admin/courses/{courseId}/learning-outcomes")
@RequiredArgsConstructor
public class AdminLearningOutcomeController {

    private final AdminLearningOutcomeService service;
    private final AuditLogService auditLogService;

    @GetMapping
    public List<LearningOutcomeResponse> list(@PathVariable UUID courseId) {
        return service.list(courseId);
    }

    @PostMapping
    @Transactional
    public LearningOutcomeResponse create(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID courseId,
                                          @Valid @RequestBody CreateLearningOutcomeRequest request) {
        UUID adminId = UUID.fromString(jwt.getSubject());
        LearningOutcomeResponse response = service.create(courseId, request);
        auditLogService.record(adminId, "CREATE_LEARNING_OUTCOME", "LEARNING_OUTCOME", response.id(),
                Map.of("courseId", courseId.toString(), "code", response.code()));
        return response;
    }

    @PatchMapping("/{loId}")
    @Transactional
    public LearningOutcomeResponse update(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID courseId,
                                          @PathVariable UUID loId,
                                          @Valid @RequestBody UpdateLearningOutcomeRequest request) {
        UUID adminId = UUID.fromString(jwt.getSubject());
        LearningOutcomeResponse response = service.update(courseId, loId, request);
        auditLogService.record(adminId, "UPDATE_LEARNING_OUTCOME", "LEARNING_OUTCOME", loId,
                Map.of("courseId", courseId.toString(), "code", response.code()));
        return response;
    }

    @DeleteMapping("/{loId}")
    @Transactional
    public ResponseEntity<Void> delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID courseId,
                                       @PathVariable UUID loId) {
        service.delete(courseId, loId);
        auditLogService.record(UUID.fromString(jwt.getSubject()), "DELETE_LEARNING_OUTCOME", "LEARNING_OUTCOME", loId,
                Map.of("courseId", courseId.toString()));
        return ResponseEntity.noContent().build();
    }

    @PatchMapping("/reorder")
    @Transactional
    public List<LearningOutcomeResponse> reorder(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID courseId,
                                                 @Valid @RequestBody ReorderRequest request) {
        List<LearningOutcomeResponse> response = service.reorder(courseId, request.orderedIds());
        auditLogService.record(UUID.fromString(jwt.getSubject()), "REORDER_LEARNING_OUTCOMES", "COURSE", courseId,
                Map.of("count", response.size()));
        return response;
    }
}
