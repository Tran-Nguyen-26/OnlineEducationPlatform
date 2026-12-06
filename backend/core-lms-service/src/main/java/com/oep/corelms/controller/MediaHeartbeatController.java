package com.oep.corelms.controller;

import com.oep.corelms.service.StreamHeartbeatService;
import com.oep.corelms.service.StreamHeartbeatService.HeartbeatRequest;
import com.oep.corelms.service.StreamHeartbeatService.HeartbeatResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class MediaHeartbeatController {

    private final StreamHeartbeatService streamHeartbeats;

    @PostMapping("/api/media/stream-heartbeat")
    public HeartbeatResponse heartbeat(@AuthenticationPrincipal Jwt jwt,
                                       @RequestHeader(value = "X-Device-Id", required = false) String deviceId,
                                       @RequestBody HeartbeatRequest request) {
        return streamHeartbeats.recordHeartbeat(
                UUID.fromString(jwt.getSubject()),
                jwt.getClaimAsString("role"),
                request,
                deviceId);
    }
}
