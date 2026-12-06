package com.oep.corelms.dto.student;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record CertificateResponse(
        UUID id,
        String certificateNumber,
        Instant issuedAt,
        String studentFullName,
        String studentEmail,
        String courseTitle,
        String subjectName,
        BigDecimal finalPercent,
        boolean revoked,
        String revocationReason,
        boolean signatureValid,
        String badgeKid,
        String openBadgeUrl,
        Map<String, Object> openBadgeJson,
        String openBadgeJwt) {

    public CertificateResponse(
            UUID id,
            String certificateNumber,
            Instant issuedAt,
            String studentFullName,
            String studentEmail,
            String courseTitle,
            String subjectName) {
        this(id, certificateNumber, issuedAt, studentFullName, studentEmail, courseTitle, subjectName,
                null, false, null, false, null, null, null, null);
    }
}
