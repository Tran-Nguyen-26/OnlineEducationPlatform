package com.oep.corelms.service;

import com.oep.corelms.dto.student.CertificateResponse;
import com.oep.corelms.repository.CertificateRepository;
import com.oep.corelms.repository.EnrollmentRepository;
import com.oep.corelms.repository.UserProfileRepository;
import com.oep.coremodel.entity.enrollment.Certificate;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.identity.UserProfile;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** Certificates (GAPS.md "Nhóm A"): auto-issued once per enrollment when COMPLETED, signed as Open Badges 3.0. */
@Service
@RequiredArgsConstructor
public class CertificateService {

    private static final String ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final int CODE_LENGTH = 8;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final CertificateRepository certificates;
    private final EnrollmentRepository enrollments;
    private final UserProfileRepository userProfiles;
    private final FinalGradeService finalGradeService;
    private final OpenBadgeService openBadgeService;
    private final EventNotifier notifier;

    /** No-op if a certificate for this enrollment already exists (e.g. Admin flips status back and forth). */
    @Transactional
    public void issueIfAbsent(Enrollment enrollment) {
        Double computed = finalGradeService.standing(enrollment.getCourse(), enrollment).finalPercent();
        issueIfAbsent(enrollment, computed);
    }

    @Transactional
    public Certificate issueIfAbsent(Enrollment enrollment, Double finalPercentValue) {
        Certificate existing = certificates.findByEnrollment_Id(enrollment.getId()).orElse(null);
        if (existing != null) {
            return ensureOpenBadgePopulated(existing);
        }
        BigDecimal finalPercent = toScaledPercent(finalPercentValue);
        Certificate certificate = new Certificate();
        certificate.setEnrollment(enrollment);
        certificate.setCertificateNumber(generateUniqueNumber());
        certificate.setFinalPercent(finalPercent);
        Certificate saved = certificates.saveAndFlush(certificate);

        String fullName = resolveFullName(enrollment);
        OpenBadgeService.SignedBadge badge = openBadgeService.issueCredential(saved, enrollment, fullName, finalPercent);
        saved.setOpenBadgeJson(badge.badgeJson());
        saved.setOpenBadgeJwt(badge.compactJwt());
        saved.setBadgeKid(badge.kid());
        saved = certificates.saveAndFlush(saved);

        notifier.send(enrollment.getStudent().getId(), "CERTIFICATE_ISSUED", "Bạn đã nhận chứng chỉ",
                "Chúc mừng! Chứng chỉ khóa \"" + enrollment.getCourse().getTitle() + "\" (" + saved.getCertificateNumber() + ") đã sẵn sàng.",
                "certificate:" + enrollment.getId(), enrollment.getCourse().getId());
        return saved;
    }

    @Transactional
    public CertificateResponse getForStudent(UUID enrollmentId, UUID studentId) {
        Enrollment enrollment = enrollments.findById(enrollmentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Enrollment not found"));
        if (!enrollment.getStudent().getId().equals(studentId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "Not your enrollment");
        }
        Certificate certificate = certificates.findByEnrollment_Id(enrollmentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "No certificate issued for this enrollment yet"));
        certificate = ensureOpenBadgePopulated(certificate);
        return toResponse(certificate);
    }

    @Transactional
    public CertificateResponse verify(String certificateNumber) {
        Certificate certificate = certificates.findByCertificateNumber(certificateNumber)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Certificate not found"));
        certificate = ensureOpenBadgePopulated(certificate);
        return toPublicResponse(certificate);
    }

    @Transactional
    public Map<String, Object> getBadgeJson(String certificateNumber) {
        Certificate certificate = certificates.findByCertificateNumber(certificateNumber)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Certificate not found"));
        certificate = ensureOpenBadgePopulated(certificate);
        return openBadgeService.parseJson(certificate.getOpenBadgeJson());
    }

    /** Revokes an issued certificate with an explicit audit reason; idempotency is rejected once already revoked. */
    @Transactional
    public CertificateResponse revoke(String certificateNumber, String reason) {
        String normalizedCode = certificateNumber == null ? "" : certificateNumber.trim();
        String normalizedReason = reason == null ? "" : reason.trim();
        if (normalizedCode.isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Certificate number must not be blank");
        }
        if (normalizedReason.isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Revocation reason must not be blank");
        }
        Certificate certificate = certificates.findByCertificateNumber(normalizedCode)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Certificate not found"));
        if (certificate.getRevokedAt() != null) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "Certificate is already revoked");
        }
        certificate = ensureOpenBadgePopulated(certificate);
        certificate.setRevokedAt(Instant.now());
        certificate.setRevocationReason(normalizedReason);
        Certificate saved = certificates.saveAndFlush(certificate);

        Enrollment enrollment = saved.getEnrollment();
        notifier.send(enrollment.getStudent().getId(), "CERTIFICATE_REVOKED", "Chứng chỉ đã bị thu hồi",
                "Chứng chỉ " + saved.getCertificateNumber() + " đã bị thu hồi. Lý do: " + normalizedReason,
                "certificate:" + enrollment.getId(), enrollment.getCourse().getId());
        return toResponse(saved);
    }

    private Certificate ensureOpenBadgePopulated(Certificate certificate) {
        if (certificate.getOpenBadgeJson() != null && certificate.getOpenBadgeJwt() != null) {
            return certificate;
        }
        Enrollment enrollment = certificate.getEnrollment();
        BigDecimal finalPercent = certificate.getFinalPercent();
        if (finalPercent == null) {
            Double computed = finalGradeService.standing(enrollment.getCourse(), enrollment).finalPercent();
            finalPercent = toScaledPercent(computed);
            certificate.setFinalPercent(finalPercent);
        }
        String fullName = resolveFullName(enrollment);
        OpenBadgeService.SignedBadge badge = openBadgeService.issueCredential(certificate, enrollment, fullName, finalPercent);
        certificate.setOpenBadgeJson(badge.badgeJson());
        certificate.setOpenBadgeJwt(badge.compactJwt());
        certificate.setBadgeKid(badge.kid());
        return certificates.saveAndFlush(certificate);
    }

    private CertificateResponse toPublicResponse(Certificate certificate) {
        return buildResponse(certificate, null);
    }

    private CertificateResponse toResponse(Certificate certificate) {
        return buildResponse(certificate, certificate.getEnrollment().getStudent().getEmail());
    }

    private CertificateResponse buildResponse(Certificate certificate, String studentEmail) {
        Enrollment enrollment = certificate.getEnrollment();
        String fullName = resolveFullName(enrollment);
        boolean signatureValid = openBadgeService.verifySignature(certificate.getOpenBadgeJwt());
        Map<String, Object> badgeJson = openBadgeService.parseJson(certificate.getOpenBadgeJson());
        return new CertificateResponse(
                certificate.getId(),
                certificate.getCertificateNumber(),
                certificate.getIssuedAt(),
                fullName,
                studentEmail,
                enrollment.getCourse().getTitle(),
                enrollment.getCourse().getSubject().getName(),
                certificate.getFinalPercent(),
                certificate.getRevokedAt() != null,
                certificate.getRevocationReason(),
                signatureValid,
                certificate.getBadgeKid(),
                OpenBadgeService.badgePath(certificate.getCertificateNumber()),
                badgeJson,
                certificate.getOpenBadgeJwt());
    }

    private String resolveFullName(Enrollment enrollment) {
        return userProfiles.findById(enrollment.getStudent().getId())
                .map(UserProfile::getFullName)
                .orElse(null);
    }

    private static BigDecimal toScaledPercent(Double value) {
        return value == null ? null : BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP);
    }

    private String generateUniqueNumber() {
        for (int attempt = 0; attempt < 10; attempt++) {
            StringBuilder sb = new StringBuilder("CERT-");
            for (int i = 0; i < CODE_LENGTH; i++) {
                sb.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
            }
            String candidate = sb.toString();
            if (!certificates.existsByCertificateNumber(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("Failed to generate a unique certificate number after 10 attempts");
    }
}
