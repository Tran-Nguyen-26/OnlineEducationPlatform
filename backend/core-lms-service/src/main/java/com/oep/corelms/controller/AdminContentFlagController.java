package com.oep.corelms.controller;

import com.oep.corelms.dto.flag.ContentFlagResponse;
import com.oep.corelms.dto.flag.ResolveContentFlagRequest;
import com.oep.corelms.service.ContentIssueFlagService;
import com.oep.coremodel.enums.ContentFlagStatus;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/admin/content-flags")
@RequiredArgsConstructor
public class AdminContentFlagController {

    private final ContentIssueFlagService flagService;

    @GetMapping
    public List<ContentFlagResponse> list(@RequestParam(required = false) UUID courseId,
                                          @RequestParam(required = false) ContentFlagStatus status) {
        return flagService.listForAdmin(courseId, status);
    }

    @PatchMapping("/{flagId}")
    public ContentFlagResponse resolve(@AuthenticationPrincipal Jwt jwt,
                                       @PathVariable UUID flagId,
                                       @Valid @RequestBody ResolveContentFlagRequest request) {
        return flagService.resolveFlag(flagId, UUID.fromString(jwt.getSubject()), request);
    }
}
