package com.oep.corelms.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSObject;
import com.nimbusds.jose.Payload;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.oep.corelms.security.JwtKeyService;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.enrollment.Certificate;
import com.oep.coremodel.entity.enrollment.Enrollment;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 1EdTech Open Badges 3.0 / W3C Verifiable Credential v2 builder, RS256 JWS signer, and verifier.
 * Enforces GAP-03 / INV-16: learner emails are NEVER included anywhere in Open Badge payloads or JWS tokens.
 */
@Service
@RequiredArgsConstructor
public class OpenBadgeService {

    private static final String CONTEXT_VC_V2 = "https://www.w3.org/ns/credentials/v2";
    private static final String CONTEXT_OB_V3 = "https://purl.imsglobal.org/spec/ob/v3p0/context-3.0.3.json";
    private static final String ISSUER_NAME = "Online Education Platform (OEP)";
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final JwtKeyService jwtKeyService;
    private final ObjectMapper objectMapper;

    @Value("${oep.public-base-url:${oep.auth.frontend-base-url:http://localhost:8080}}")
    private String publicBaseUrl;

    public record SignedBadge(Map<String, Object> badgeMap, String badgeJson, String compactJwt, String kid) {}

    public Map<String, Object> issuerProfile() {
        Map<String, Object> profile = new LinkedHashMap<>();
        profile.put("@context", List.of(CONTEXT_VC_V2, CONTEXT_OB_V3));
        profile.put("id", issuerId());
        profile.put("type", List.of("Profile"));
        profile.put("name", ISSUER_NAME);
        profile.put("url", normalizedBaseUrl());
        profile.put("description", "Official credential issuer for Online Education Platform.");
        return profile;
    }

    public SignedBadge issueCredential(Certificate cert, Enrollment enrollment, String fullName, BigDecimal finalPercent) {
        Course course = enrollment.getCourse();
        UUID studentId = enrollment.getStudent().getId();
        Instant issuedAt = cert.getIssuedAt() != null ? cert.getIssuedAt() : Instant.now();

        Map<String, Object> issuerRef = new LinkedHashMap<>();
        issuerRef.put("id", issuerId());
        issuerRef.put("type", List.of("Profile"));
        issuerRef.put("name", ISSUER_NAME);
        issuerRef.put("url", normalizedBaseUrl());

        Map<String, Object> achievement = new LinkedHashMap<>();
        achievement.put("id", "urn:oep:course:" + course.getId());
        achievement.put("type", List.of("Achievement"));
        achievement.put("name", course.getTitle());
        achievement.put("description", "Hoàn thành khóa học " + course.getTitle() + " (" + course.getSubject().getName() + ")");
        achievement.put("fieldOfStudy", course.getSubject().getName());
        achievement.put("criteria", Map.of("narrative", "Hoàn thành đầy đủ bài học bắt buộc và đạt chuẩn đánh giá khóa học."));

        Map<String, Object> subject = new LinkedHashMap<>();
        subject.put("id", "urn:oep:learner:" + sha256Hex(studentId.toString()));
        subject.put("type", List.of("AchievementSubject"));
        subject.put("name", fullName != null && !fullName.isBlank() ? fullName : "Learner");
        subject.put("achievement", achievement);
        if (finalPercent != null) {
            BigDecimal scaled = finalPercent.setScale(2, RoundingMode.HALF_UP);
            subject.put("result", List.of(Map.of(
                    "type", "Result",
                    "achievedLevel", scaled.toPlainString() + "%",
                    "value", scaled.doubleValue()
            )));
        }

        Map<String, Object> vc = new LinkedHashMap<>();
        vc.put("@context", List.of(CONTEXT_VC_V2, CONTEXT_OB_V3));
        vc.put("id", normalizedBaseUrl() + badgePath(cert.getCertificateNumber()));
        vc.put("type", List.of("VerifiableCredential", "OpenBadgeCredential"));
        vc.put("name", course.getTitle());
        vc.put("issuer", issuerRef);
        vc.put("validFrom", issuedAt.toString());
        vc.put("credentialSubject", subject);

        String json = toJson(vc);
        RSAKey rsaKey = jwtKeyService.getRsaKey();
        String compactJwt = signCompactJws(json, rsaKey);
        return new SignedBadge(vc, json, compactJwt, rsaKey.getKeyID());
    }

    public boolean verifySignature(String compactJwt) {
        if (compactJwt == null || compactJwt.isBlank()) {
            return false;
        }
        try {
            JWSObject jws = JWSObject.parse(compactJwt);
            if (!JWSAlgorithm.RS256.equals(jws.getHeader().getAlgorithm())) {
                return false;
            }
            String kid = jws.getHeader().getKeyID();
            JWKSet jwkSet = jwtKeyService.publicJwkSet();
            List<JWK> candidates;
            if (kid != null && !kid.isBlank()) {
                JWK matched = jwkSet.getKeyByKeyId(kid);
                candidates = matched != null ? List.of(matched) : List.of();
            } else {
                candidates = jwkSet.getKeys();
            }
            for (JWK jwk : candidates) {
                if (jwk instanceof RSAKey rsa && jws.verify(new RSASSAVerifier(rsa.toRSAPublicKey()))) {
                    return true;
                }
            }
            return false;
        } catch (Exception ex) {
            return false;
        }
    }

    public Map<String, Object> parseJson(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, MAP_TYPE);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Corrupt Open Badge JSON stored on certificate", ex);
        }
    }

    public static String badgePath(String certificateNumber) {
        return "/api/certificates/verify/" + certificateNumber + "/badge.json";
    }

    private String issuerId() {
        return normalizedBaseUrl() + "/api/public/open-badges/issuer";
    }

    private String normalizedBaseUrl() {
        String raw = publicBaseUrl == null || publicBaseUrl.isBlank() ? "http://localhost:8080" : publicBaseUrl.trim();
        return raw.replaceAll("/+$", "");
    }

    private String toJson(Map<String, Object> vc) {
        try {
            return objectMapper.writeValueAsString(vc);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize Open Badge credential", ex);
        }
    }

    private String signCompactJws(String payloadJson, RSAKey rsaKey) {
        try {
            JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.RS256)
                    .keyID(rsaKey.getKeyID())
                    .type(new JOSEObjectType("vc+jwt"))
                    .build();
            JWSObject jws = new JWSObject(header, new Payload(payloadJson));
            jws.sign(new RSASSASigner(rsaKey));
            return jws.serialize();
        } catch (JOSEException ex) {
            throw new IllegalStateException("Failed to sign Open Badge credential JWS", ex);
        }
    }

    private static String sha256Hex(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
