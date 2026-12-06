package com.oep.corelms.controller;

import com.oep.corelms.dto.admin.BatchInviteCodeRequest;
import com.oep.corelms.dto.admin.BatchInviteCodeResponse;
import com.oep.corelms.dto.admin.GenerateInviteCodeRequest;
import com.oep.corelms.dto.admin.InviteCodeResponse;
import com.oep.corelms.dto.admin.RevokeInviteCodeRequest;
import com.oep.corelms.service.AdminInviteCodeService;
import com.oep.corelms.service.AuditLogService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/admin/courses/{courseId}/invite-codes")
@RequiredArgsConstructor
public class AdminInviteCodeController {

    private final AdminInviteCodeService inviteCodeService;
    private final AuditLogService auditLogService;

    @PostMapping
    @org.springframework.transaction.annotation.Transactional
    public InviteCodeResponse generate(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID courseId,
                                        @Valid @RequestBody GenerateInviteCodeRequest request) {
        UUID adminId = UUID.fromString(jwt.getSubject());
        InviteCodeResponse response = inviteCodeService.generate(courseId, request.expiresAt(), request.maxUses(),
                request.codeType(), request.extensionDays(), adminId);
        auditLogService.record(adminId, "GENERATE_INVITE_CODE", "COURSE", courseId, Map.of("code", response.code()));
        return response;
    }

    @PostMapping("/batch")
    @org.springframework.transaction.annotation.Transactional
    public BatchInviteCodeResponse batchGenerate(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID courseId,
                                                 @Valid @RequestBody BatchInviteCodeRequest request) {
        UUID adminId = UUID.fromString(jwt.getSubject());
        BatchInviteCodeResponse response = inviteCodeService.batchGenerate(courseId, request, adminId);
        auditLogService.record(adminId, "GENERATE_INVITE_CODE_BATCH", "COURSE", courseId,
                Map.of("batchId", response.batchId().toString(), "count", response.count(),
                        "codeType", response.codeType().name()));
        return response;
    }

    @GetMapping
    public List<InviteCodeResponse> list(@PathVariable UUID courseId) {
        return inviteCodeService.list(courseId);
    }

    @GetMapping("/export")
    public ResponseEntity<byte[]> exportCsv(@PathVariable UUID courseId) {
        byte[] body = inviteCodeService.exportCsv(courseId).getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8"))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename("invite-codes-" + courseId + ".csv").build().toString())
                .body(body);
    }

    @PatchMapping("/{codeId}/deactivate")
    @org.springframework.transaction.annotation.Transactional
    public InviteCodeResponse deactivate(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID courseId,
                                          @PathVariable UUID codeId) {
        InviteCodeResponse response = inviteCodeService.deactivate(courseId, codeId);
        auditLogService.record(UUID.fromString(jwt.getSubject()), "DEACTIVATE_INVITE_CODE", "COURSE", courseId,
                Map.of("code", response.code()));
        return response;
    }

    @PatchMapping("/{codeId}/revoke")
    @org.springframework.transaction.annotation.Transactional
    public InviteCodeResponse revoke(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID courseId,
                                     @PathVariable UUID codeId,
                                     @Valid @RequestBody(required = false) RevokeInviteCodeRequest request) {
        String reason = request == null ? null : request.reason();
        InviteCodeResponse response = inviteCodeService.revoke(courseId, codeId, reason);
        auditLogService.record(UUID.fromString(jwt.getSubject()), "REVOKE_INVITE_CODE", "COURSE", courseId,
                Map.of("codeId", codeId.toString(), "code", response.code(),
                        "reason", reason == null ? "" : reason));
        return response;
    }

    @PostMapping("/{codeId}/reissue")
    @org.springframework.transaction.annotation.Transactional
    public InviteCodeResponse reissue(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID courseId,
                                      @PathVariable UUID codeId) {
        UUID adminId = UUID.fromString(jwt.getSubject());
        InviteCodeResponse response = inviteCodeService.reissue(courseId, codeId, adminId);
        auditLogService.record(adminId, "REISSUE_INVITE_CODE", "COURSE", courseId,
                Map.of("oldCodeId", codeId.toString(), "newCodeId", response.id().toString(), "newCode", response.code()));
        return response;
    }
}
