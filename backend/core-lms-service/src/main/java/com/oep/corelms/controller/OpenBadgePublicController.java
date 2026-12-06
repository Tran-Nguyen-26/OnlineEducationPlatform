package com.oep.corelms.controller;

import com.oep.corelms.security.JwtKeyService;
import com.oep.corelms.service.OpenBadgeService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Public unauthenticated endpoints for 1EdTech Open Badges 3.0 issuer profile and JWK set verification. */
@RestController
@RequestMapping("/api/public/open-badges")
@RequiredArgsConstructor
public class OpenBadgePublicController {

    private final OpenBadgeService openBadgeService;
    private final JwtKeyService jwtKeyService;

    @GetMapping("/issuer")
    public Map<String, Object> issuerProfile() {
        return openBadgeService.issuerProfile();
    }

    @GetMapping("/jwks.json")
    public Map<String, Object> jwks() {
        return jwtKeyService.publicJwkSet().toJSONObject();
    }
}
