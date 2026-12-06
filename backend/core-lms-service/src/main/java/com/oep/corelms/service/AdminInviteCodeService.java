package com.oep.corelms.service;

import com.oep.corelms.dto.admin.BatchInviteCodeRequest;
import com.oep.corelms.dto.admin.BatchInviteCodeResponse;
import com.oep.corelms.dto.admin.InviteCodeResponse;
import com.oep.corelms.repository.CourseInviteCodeRepository;
import com.oep.corelms.repository.CourseRepository;
import com.oep.corelms.repository.UserRepository;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.registration.CourseInviteCode;
import com.oep.coremodel.enums.InviteCodeType;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import com.oep.coremodel.util.CsvSanitizer;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Admin generates the codes students enter to unlock or extend a course. */
@Service
@RequiredArgsConstructor
public class AdminInviteCodeService {

    private static final String ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final int CODE_LENGTH = 8;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final CourseRepository courses;
    private final UserRepository users;
    private final CourseInviteCodeRepository inviteCodes;

    @Value("${oep.auth.frontend-base-url:http://localhost:5173}")
    private String frontendBaseUrl = "http://localhost:5173";

    @Transactional
    public InviteCodeResponse generate(UUID courseId, Instant expiresAt, Integer maxUses, UUID adminId) {
        return generate(courseId, expiresAt, maxUses, InviteCodeType.ENROLLMENT, null, adminId);
    }

    @Transactional
    public InviteCodeResponse generate(UUID courseId, Instant expiresAt, Integer maxUses,
                                       InviteCodeType codeType, Integer extensionDays, UUID adminId) {
        InviteCodeType resolvedType = codeType == null ? InviteCodeType.ENROLLMENT : codeType;
        validateCodeTypeParams(resolvedType, extensionDays);

        Course course = courses.findById(courseId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Course not found"));

        CourseInviteCode inviteCode = buildInviteCode(course, users.getReferenceById(adminId),
                resolvedType, resolvedType == InviteCodeType.EXTENSION ? extensionDays : null,
                expiresAt, maxUses, null, null);
        return InviteCodeResponse.from(inviteCodes.saveAndFlush(inviteCode));
    }

    @Transactional
    public BatchInviteCodeResponse batchGenerate(UUID courseId, BatchInviteCodeRequest req, UUID adminId) {
        if (req.count() < 1 || req.count() > 500) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Số lượng mã phải từ 1 đến 500");
        }
        InviteCodeType resolvedType = req.codeType() == null ? InviteCodeType.ENROLLMENT : req.codeType();
        validateCodeTypeParams(resolvedType, req.extensionDays());

        Course course = courses.findById(courseId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Course not found"));
        User admin = users.getReferenceById(adminId);
        UUID batchId = UUID.randomUUID();
        Integer resolvedExtensionDays = resolvedType == InviteCodeType.EXTENSION ? req.extensionDays() : null;

        List<CourseInviteCode> toSave = new ArrayList<>(req.count());
        for (int i = 0; i < req.count(); i++) {
            toSave.add(buildInviteCode(course, admin, resolvedType, resolvedExtensionDays,
                    req.expiresAt(), req.maxUses(), batchId, null));
        }
        List<InviteCodeResponse> saved = inviteCodes.saveAllAndFlush(toSave).stream()
                .map(InviteCodeResponse::from)
                .toList();
        return new BatchInviteCodeResponse(batchId, saved.size(), resolvedType, saved);
    }

    @Transactional(readOnly = true)
    public List<InviteCodeResponse> list(UUID courseId) {
        return inviteCodes.findByCourse_IdOrderByCreatedAtDesc(courseId).stream().map(InviteCodeResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public String exportCsv(UUID courseId) {
        if (!courses.existsById(courseId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "Course not found");
        }
        String baseUrl = frontendBaseUrl == null ? "http://localhost:5173" : frontendBaseUrl.replaceAll("/+$", "");
        StringBuilder csv = new StringBuilder("\uFEFF");
        csv.append("code,codeType,maxUses,usedCount,expiresAt,active,extensionDays,enrollUrl\n");
        for (CourseInviteCode c : inviteCodes.findByCourse_IdOrderByCreatedAtDesc(courseId)) {
            String enrollUrl = baseUrl + "/student/explore?courseId=" + courseId + "&code=" + c.getCode();
            csv.append(CsvSanitizer.escape(c.getCode())).append(',')
                    .append(CsvSanitizer.escape(c.getCodeType() != null ? c.getCodeType().name() : InviteCodeType.ENROLLMENT.name())).append(',')
                    .append(CsvSanitizer.escape(c.getMaxUses() == null ? "" : String.valueOf(c.getMaxUses()))).append(',')
                    .append(CsvSanitizer.escape(String.valueOf(c.getUsedCount()))).append(',')
                    .append(CsvSanitizer.escape(c.getExpiresAt() == null ? "" : c.getExpiresAt().toString())).append(',')
                    .append(CsvSanitizer.escape(String.valueOf(c.isActive()))).append(',')
                    .append(CsvSanitizer.escape(c.getExtensionDays() == null ? "" : String.valueOf(c.getExtensionDays()))).append(',')
                    .append(CsvSanitizer.escape(enrollUrl)).append('\n');
        }
        return csv.toString();
    }

    @Transactional
    public InviteCodeResponse deactivate(UUID courseId, UUID codeId) {
        CourseInviteCode inviteCode = inviteCodes.findByIdAndCourse_Id(codeId, courseId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Invite code not found"));
        inviteCode.setActive(false);
        return InviteCodeResponse.from(inviteCodes.saveAndFlush(inviteCode));
    }

    @Transactional
    public InviteCodeResponse revoke(UUID courseId, UUID codeId, String reason) {
        CourseInviteCode inviteCode = inviteCodes.findByIdAndCourseIdForUpdate(codeId, courseId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Invite code not found"));
        inviteCode.setActive(false);
        if (inviteCode.getRevokedAt() == null) {
            inviteCode.setRevokedAt(Instant.now());
        }
        if (reason != null && !reason.isBlank()) {
            String trimmed = reason.trim();
            inviteCode.setRevokedReason(trimmed.length() <= 255 ? trimmed : trimmed.substring(0, 255));
        }
        return InviteCodeResponse.from(inviteCodes.saveAndFlush(inviteCode));
    }

    @Transactional
    public InviteCodeResponse reissue(UUID courseId, UUID codeId, UUID adminId) {
        CourseInviteCode old = inviteCodes.findByIdAndCourseIdForUpdate(codeId, courseId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Invite code not found"));
        Instant now = Instant.now();
        if (old.isActive()) {
            old.setActive(false);
            if (old.getRevokedAt() == null) {
                old.setRevokedAt(now);
            }
            if (old.getRevokedReason() == null) {
                old.setRevokedReason("REISSUED");
            }
            inviteCodes.save(old);
        }

        Integer newMaxUses = null;
        if (old.getMaxUses() != null) {
            int remaining = old.getMaxUses() - old.getUsedCount();
            newMaxUses = remaining > 0 ? remaining : 1;
        }
        CourseInviteCode replacement = buildInviteCode(
                old.getCourse(),
                users.getReferenceById(adminId),
                old.getCodeType() != null ? old.getCodeType() : InviteCodeType.ENROLLMENT,
                old.getExtensionDays(),
                old.getExpiresAt(),
                newMaxUses,
                old.getBatchId(),
                old.getId());
        return InviteCodeResponse.from(inviteCodes.saveAndFlush(replacement));
    }

    private void validateCodeTypeParams(InviteCodeType codeType, Integer extensionDays) {
        if (codeType == InviteCodeType.EXTENSION && (extensionDays == null || extensionDays <= 0)) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Mã gia hạn bắt buộc phải có số ngày gia hạn > 0");
        }
    }

    private CourseInviteCode buildInviteCode(Course course, User admin, InviteCodeType codeType,
                                             Integer extensionDays, Instant expiresAt, Integer maxUses,
                                             UUID batchId, UUID reissuedFromId) {
        CourseInviteCode inviteCode = new CourseInviteCode();
        inviteCode.setCourse(course);
        inviteCode.setCode(generateUniqueCode());
        inviteCode.setCodeType(codeType);
        inviteCode.setExtensionDays(extensionDays);
        inviteCode.setExpiresAt(expiresAt);
        inviteCode.setMaxUses(maxUses);
        inviteCode.setBatchId(batchId);
        inviteCode.setReissuedFromId(reissuedFromId);
        inviteCode.setCreatedBy(admin);
        return inviteCode;
    }

    private String generateUniqueCode() {
        for (int attempt = 0; attempt < 10; attempt++) {
            StringBuilder sb = new StringBuilder(CODE_LENGTH);
            for (int i = 0; i < CODE_LENGTH; i++) {
                sb.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
            }
            String candidate = sb.toString();
            if (!inviteCodes.existsByCode(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("Failed to generate a unique invite code after 10 attempts");
    }
}
