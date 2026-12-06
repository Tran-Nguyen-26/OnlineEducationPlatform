package com.oep.corelms.controller;

import com.oep.corelms.dto.admin.RubricCriterionRequest;
import com.oep.corelms.dto.admin.RubricCriterionResponse;
import com.oep.corelms.service.AdminRubricService;
import com.oep.corelms.service.AuditLogService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Validated
@RestController
@RequestMapping("/api/admin/assignments/{assignmentId}/rubric")
@RequiredArgsConstructor
public class AdminRubricController {

    private final AdminRubricService rubricService;
    private final AuditLogService auditLogService;

    @GetMapping
    public List<RubricCriterionResponse> list(@PathVariable UUID assignmentId) {
        return rubricService.list(assignmentId);
    }

    @PutMapping
    @Transactional
    public List<RubricCriterionResponse> replace(@AuthenticationPrincipal Jwt jwt,
                                                 @PathVariable UUID assignmentId,
                                                 @Valid @RequestBody List<RubricCriterionRequest> criteria) {
        List<RubricCriterionResponse> response = rubricService.replace(assignmentId, criteria);
        auditLogService.record(UUID.fromString(jwt.getSubject()), "UPDATE_ASSIGNMENT_RUBRIC", "ASSIGNMENT",
                assignmentId, Map.of("criteriaCount", response.size()));
        return response;
    }
}
