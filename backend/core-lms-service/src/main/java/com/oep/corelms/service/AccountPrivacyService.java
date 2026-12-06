package com.oep.corelms.service;

import com.oep.corelms.dto.admin.PageResponse;
import com.oep.corelms.repository.AccountPrivacyRequestRepository;
import com.oep.corelms.repository.AuthIdentityRepository;
import com.oep.corelms.repository.RefreshTokenRepository;
import com.oep.corelms.repository.UserRepository;
import com.oep.corelms.security.TokenRevocationService;
import com.oep.coremodel.entity.identity.AccountPrivacyRequest;
import com.oep.coremodel.entity.identity.AuthIdentity;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.enums.AccountStatus;
import com.oep.coremodel.enums.AuthProvider;
import com.oep.coremodel.enums.PrivacyRequestStatus;
import com.oep.coremodel.enums.PrivacyRequestType;
import com.oep.coremodel.enums.UserRole;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Self-service account lock / personal data deletion request lifecycle (Law 91/2025 & Decree 356/2025).
 */
@Service
@RequiredArgsConstructor
public class AccountPrivacyService {

    private final AccountPrivacyRequestRepository requests;
    private final UserRepository users;
    private final AuthIdentityRepository authIdentities;
    private final PasswordEncoder passwordEncoder;
    private final RefreshTokenRepository refreshTokens;
    private final TokenRevocationService tokenRevocation;
    private final DataPrivacyService dataPrivacy;
    private final EventNotifier notifier;
    private final AuditLogService audit;

    public record SubmitPrivacyRequest(
            @NotNull PrivacyRequestType requestType,
            @NotBlank String currentPassword,
            @Size(max = 1000) String reason) {}

    public record ProcessPrivacyRequest(@Size(max = 1000) String adminNote) {}

    public record PrivacyRequestResponse(
            UUID id,
            UUID userId,
            String userEmail,
            PrivacyRequestType requestType,
            PrivacyRequestStatus status,
            String reason,
            Instant requestedAt,
            UUID processedBy,
            Instant processedAt,
            String adminNote) {

        static PrivacyRequestResponse from(AccountPrivacyRequest r) {
            return new PrivacyRequestResponse(
                    r.getId(),
                    r.getUser().getId(),
                    r.getUser().getEmail(),
                    r.getRequestType(),
                    r.getStatus(),
                    r.getReason(),
                    r.getRequestedAt(),
                    r.getProcessedBy() == null ? null : r.getProcessedBy().getId(),
                    r.getProcessedAt(),
                    r.getAdminNote());
        }
    }

    @Transactional
    public PrivacyRequestResponse submit(UUID userId, SubmitPrivacyRequest req) {
        User user = users.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "User not found"));
        if (user.isRootAdmin()) {
            throw new BusinessException(ErrorCode.ROOT_ADMIN_PROTECTED, "Tài khoản Root Admin không thể tự khóa hoặc yêu cầu xóa");
        }
        AuthIdentity identity = authIdentities.findByUser_IdAndProvider(userId, AuthProvider.LOCAL)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Local credentials not found"));
        if (!passwordEncoder.matches(req.currentPassword(), identity.getPasswordHash())) {
            throw new BusinessException(ErrorCode.INVALID_CURRENT_PASSWORD, "Mật khẩu hiện tại không đúng");
        }

        String trimmedReason = req.reason() == null || req.reason().isBlank() ? null : req.reason().trim();
        Instant now = Instant.now();

        if (req.requestType() == PrivacyRequestType.LOCK) {
            user.setAccountStatus(AccountStatus.DISABLED);
            users.save(user);
            refreshTokens.findByUser_IdAndRevokedFalse(userId).forEach(rt -> {
                rt.setRevoked(true);
                tokenRevocation.revokeJti(rt.getAccessJti());
            });
            refreshTokens.revokeAllForUser(userId);
            tokenRevocation.revokeAllAccessTokens(userId);

            AccountPrivacyRequest saved = new AccountPrivacyRequest();
            saved.setUser(user);
            saved.setRequestType(PrivacyRequestType.LOCK);
            saved.setStatus(PrivacyRequestStatus.APPROVED);
            saved.setReason(trimmedReason);
            saved.setRequestedAt(now);
            saved.setProcessedBy(user);
            saved.setProcessedAt(now);
            saved.setAdminNote("Tự khóa tài khoản theo yêu cầu chủ thể dữ liệu");
            saved = requests.save(saved);

            audit.record(userId, "SELF_LOCK_ACCOUNT", "USER", userId,
                    trimmedReason == null ? Map.of() : Map.of("reason", trimmedReason));
            return PrivacyRequestResponse.from(saved);
        }

        if (requests.existsByUser_IdAndRequestTypeAndStatus(userId, PrivacyRequestType.DELETE, PrivacyRequestStatus.PENDING)) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "Bạn đã có yêu cầu xóa dữ liệu đang chờ duyệt");
        }

        AccountPrivacyRequest saved = new AccountPrivacyRequest();
        saved.setUser(user);
        saved.setRequestType(PrivacyRequestType.DELETE);
        saved.setStatus(PrivacyRequestStatus.PENDING);
        saved.setReason(trimmedReason);
        saved.setRequestedAt(now);
        saved = requests.save(saved);

        for (User admin : users.findByRoleAndAccountStatus(UserRole.ADMIN, AccountStatus.ACTIVE)) {
            notifier.send(admin.getId(), "PRIVACY_DELETE_REQUESTED",
                    "Yêu cầu xóa dữ liệu cá nhân mới",
                    "Người dùng " + user.getEmail() + " vừa gửi yêu cầu xóa/ẩn danh hóa dữ liệu cá nhân.",
                    "privacy-del-req:" + saved.getId() + ":" + admin.getId(),
                    null);
        }
        audit.record(userId, "PRIVACY_DELETE_REQUESTED", "PRIVACY_REQUEST", saved.getId(),
                trimmedReason == null ? Map.of() : Map.of("reason", trimmedReason));
        return PrivacyRequestResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public List<PrivacyRequestResponse> myRequests(UUID userId) {
        return requests.findByUser_IdOrderByRequestedAtDesc(userId).stream()
                .map(PrivacyRequestResponse::from)
                .toList();
    }

    @Transactional
    public void cancel(UUID userId, UUID requestId) {
        AccountPrivacyRequest req = requests.findById(requestId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Yêu cầu không tồn tại"));
        if (!req.getUser().getId().equals(userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "Không có quyền hủy yêu cầu này");
        }
        if (req.getStatus() != PrivacyRequestStatus.PENDING) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "Chỉ có thể hủy yêu cầu đang chờ xử lý");
        }
        req.setStatus(PrivacyRequestStatus.CANCELLED);
        requests.save(req);
        audit.record(userId, "PRIVACY_REQUEST_CANCELLED", "PRIVACY_REQUEST", req.getId(), Map.of());
    }

    @Transactional(readOnly = true)
    public PageResponse<PrivacyRequestResponse> listForAdmin(PrivacyRequestStatus status, int page, int size) {
        var pageable = PageRequest.of(Math.max(0, page), Math.min(100, Math.max(1, size)));
        return PageResponse.of(requests.findAllForAdmin(status, pageable), PrivacyRequestResponse::from);
    }

    @Transactional
    public PrivacyRequestResponse approveDelete(UUID requestId, UUID adminId, String adminNote) {
        AccountPrivacyRequest req = requests.findById(requestId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Yêu cầu không tồn tại"));
        if (req.getStatus() != PrivacyRequestStatus.PENDING || req.getRequestType() != PrivacyRequestType.DELETE) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "Yêu cầu không ở trạng thái chờ phê duyệt xóa");
        }
        User target = req.getUser();
        if (target.isRootAdmin()) {
            throw new BusinessException(ErrorCode.ROOT_ADMIN_PROTECTED, "Không thể ẩn danh tài khoản Root Admin");
        }

        String placeholder = dataPrivacy.anonymize(target.getId(), adminId);
        req.setStatus(PrivacyRequestStatus.APPROVED);
        req.setProcessedBy(users.getReferenceById(adminId));
        req.setProcessedAt(Instant.now());
        req.setAdminNote(adminNote == null || adminNote.isBlank() ? "Đã phê duyệt ẩn danh hóa PII theo Luật 91/2025" : adminNote.trim());
        req = requests.save(req);

        audit.record(adminId, "PRIVACY_DELETE_APPROVED", "PRIVACY_REQUEST", req.getId(),
                Map.of("targetUserId", target.getId().toString(), "anonymizedEmail", placeholder));
        return PrivacyRequestResponse.from(req);
    }

    @Transactional
    public PrivacyRequestResponse rejectDelete(UUID requestId, UUID adminId, String adminNote) {
        if (adminNote == null || adminNote.isBlank()) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Vui lòng nhập lý do từ chối yêu cầu");
        }
        AccountPrivacyRequest req = requests.findById(requestId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Yêu cầu không tồn tại"));
        if (req.getStatus() != PrivacyRequestStatus.PENDING) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "Yêu cầu không ở trạng thái chờ xử lý");
        }

        req.setStatus(PrivacyRequestStatus.REJECTED);
        req.setProcessedBy(users.getReferenceById(adminId));
        req.setProcessedAt(Instant.now());
        req.setAdminNote(adminNote.trim());
        req = requests.save(req);

        notifier.send(req.getUser().getId(), "PRIVACY_DELETE_REJECTED",
                "Yêu cầu xóa dữ liệu cá nhân bị từ chối",
                "Quản trị viên đã từ chối yêu cầu xóa tài khoản của bạn. Lý do: " + req.getAdminNote(),
                "privacy-del-rej:" + req.getId(),
                null);
        audit.record(adminId, "PRIVACY_DELETE_REJECTED", "PRIVACY_REQUEST", req.getId(),
                Map.of("targetUserId", req.getUser().getId().toString(), "adminNote", req.getAdminNote()));
        return PrivacyRequestResponse.from(req);
    }
}
