package com.oep.corelms.service;

import com.oep.corelms.dto.admin.AdminUserDetailResponse;
import com.oep.corelms.dto.admin.AdminUserResponse;
import com.oep.corelms.dto.admin.CreateAdminRequest;
import com.oep.corelms.dto.admin.CreateStudentRequest;
import com.oep.corelms.dto.admin.PageResponse;
import com.oep.corelms.repository.CourseInstructorRepository;
import com.oep.corelms.repository.EnrollmentRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import com.oep.corelms.dto.admin.CreateTeacherRequest;
import com.oep.corelms.dto.admin.CreateTeacherResponse;
import com.oep.corelms.repository.AuthIdentityRepository;
import com.oep.corelms.repository.RefreshTokenRepository;
import com.oep.corelms.repository.UserProfileRepository;
import com.oep.corelms.repository.UserRepository;
import com.oep.corelms.security.RandomPasswordGenerator;
import com.oep.coremodel.entity.identity.AuthIdentity;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.identity.UserProfile;
import com.oep.coremodel.enums.AccountStatus;
import com.oep.coremodel.enums.AuthProvider;
import com.oep.coremodel.enums.UserRole;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/** Admin-only: create teacher accounts, list/filter all users, toggle active/disabled. */
@Service
@RequiredArgsConstructor
public class AdminUserService {

    private final UserRepository users;
    private final com.oep.corelms.security.TokenRevocationService tokenRevocation;
    private final RefreshTokenRepository refreshTokens;
    private final AuthIdentityRepository authIdentities;
    private final UserProfileRepository userProfiles;
    private final PasswordEncoder passwordEncoder;
    private final EnrollmentRepository enrollments;
    private final CourseInstructorRepository courseInstructors;
    private final TuitionPaymentService tuitionPaymentService;
    private final EventNotifier eventNotifier;

    @Value("${oep.auth.frontend-base-url:http://localhost:5173}")
    private String frontendBaseUrl = "http://localhost:5173";

    @Transactional
    public CreateTeacherResponse createTeacher(CreateTeacherRequest request) {
        return createAccount(request.email(), request.fullName(), UserRole.INSTRUCTOR);
    }

    /** Only Root Admin may provision another ADMIN account (INV-01). */
    @Transactional
    public CreateTeacherResponse createAdmin(CreateAdminRequest request, UUID actingAdminId) {
        User acting = users.findById(actingAdminId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Acting admin not found"));
        if (!acting.isRootAdmin()) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "Chỉ Root Admin mới có quyền tạo tài khoản Quản trị viên");
        }
        return createAccount(request.email(), request.fullName(), UserRole.ADMIN);
    }

    private CreateTeacherResponse createAccount(String rawEmail, String fullName, UserRole role) {
        String email = rawEmail == null ? "" : rawEmail.trim().toLowerCase(java.util.Locale.ROOT);
        if (users.findByEmailIgnoreCase(email).isPresent()) {
            throw new BusinessException(ErrorCode.EMAIL_ALREADY_REGISTERED, "Email already registered");
        }

        User user = new User();
        user.setEmail(email);
        user.setRole(role);
        user.setAccountStatus(AccountStatus.ACTIVE);
        user.setRootAdmin(false);
        user.setEmailVerifiedAt(java.time.Instant.now());
        user = users.save(user);

        String temporaryPassword = RandomPasswordGenerator.generate();
        AuthIdentity identity = new AuthIdentity();
        identity.setUser(user);
        identity.setProvider(AuthProvider.LOCAL);
        identity.setPasswordHash(passwordEncoder.encode(temporaryPassword));
        identity.setMustChangePassword(true);
        authIdentities.save(identity);

        UserProfile profile = new UserProfile();
        profile.setUser(user);
        profile.setFullName(fullName);
        userProfiles.save(profile);

        enqueueProvisioningEmail(eventNotifier, frontendBaseUrl, user, fullName, temporaryPassword);

        return new CreateTeacherResponse(user.getId(), user.getEmail(), fullName, temporaryPassword);
    }

    static void enqueueProvisioningEmail(EventNotifier eventNotifier, String frontendBaseUrl,
                                         User user, String fullName, String temporaryPassword) {
        String base = (frontendBaseUrl == null || frontendBaseUrl.isBlank())
                ? "http://localhost:5173"
                : (frontendBaseUrl.endsWith("/") ? frontendBaseUrl.substring(0, frontendBaseUrl.length() - 1) : frontendBaseUrl);
        String loginUrl = base + "/login";
        String displayName = (fullName == null || fullName.isBlank()) ? user.getEmail() : fullName;
        String title = "Tài khoản OEP của bạn đã được tạo";
        String body = "Xin chào " + displayName + ",\n\n"
                + "Tài khoản của bạn đã được tạo trên hệ thống OEP.\n"
                + "Đăng nhập tại: " + loginUrl + "\n"
                + "Email: " + user.getEmail() + "\n"
                + "Mật khẩu tạm thời: " + temporaryPassword + "\n\n"
                + "Vui lòng đăng nhập và đổi mật khẩu ở lần đầu truy cập.";
        eventNotifier.sendEmailDirect(
                user.getId(),
                "ACCOUNT_PROVISIONED",
                title,
                body,
                "account_provisioned:" + user.getId());
    }

    /** Same temporary-password flow as teachers: shown once to the admin, user must change it at first login. */
    @Transactional
    public CreateTeacherResponse createStudent(CreateStudentRequest request) {
        return createAccount(request.email(), request.fullName(), UserRole.STUDENT);
    }

    @Transactional(readOnly = true)
    public PageResponse<AdminUserResponse> search(String q, UserRole role, AccountStatus status, int page, int size) {
        String like = q == null || q.isBlank() ? "%" : "%" + q.trim().toLowerCase() + "%";
        var pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100), Sort.by(Sort.Direction.DESC, "createdAt"));
        return PageResponse.of(users.search(role, status, like, pageable), this::toResponse);
    }

    @Transactional(readOnly = true)
    public AdminUserDetailResponse detail(UUID id) {
        User user = users.findById(id).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "User not found"));
        UserProfile p = userProfiles.findById(id).orElse(null);
        var enrollmentRows = enrollments.findByStudentIdOrderByEnrolledAtDesc(id).stream().map(e -> {
            var fee = e.getCourse().getFeeAmount();
            var paid = tuitionPaymentService.totalPaid(e.getId());
            return new AdminUserDetailResponse.EnrollmentSummary(e.getId(), e.getCourse().getId(), e.getCourse().getTitle(),
                    e.getStatus().name(), e.getEnrolledAt(), fee, paid, tuitionPaymentService.status(fee, paid));
        }).toList();
        var assigned = courseInstructors.findByInstructor_IdOrderByAddedAtDesc(id).stream()
                .map(ci -> new AdminUserDetailResponse.AssignedCourse(ci.getCourse().getId(), ci.getCourse().getTitle(),
                        ci.getCourse().getLifecycleStatus().name())).toList();
        return new AdminUserDetailResponse(user.getId(), user.getEmail(), user.getRole(), user.getAccountStatus(),
                user.isRootAdmin(), user.getCreatedAt(),
                p == null ? null : p.getFullName(), p == null ? null : p.getPhone(), p == null ? null : p.getDateOfBirth(),
                p == null ? null : p.getOrganization(), p == null ? null : p.getBio(), enrollmentRows, assigned);
    }

    @Transactional(readOnly = true)
    public List<AdminUserResponse> list(UserRole roleFilter, AccountStatus statusFilter) {
        List<User> result;
        if (roleFilter != null && statusFilter != null) {
            result = users.findByRoleAndAccountStatus(roleFilter, statusFilter);
        } else if (roleFilter != null) {
            result = users.findByRole(roleFilter);
        } else if (statusFilter != null) {
            result = users.findByAccountStatus(statusFilter);
        } else {
            result = users.findAll();
        }
        return result.stream().map(this::toResponse).toList();
    }

    @Transactional
    public AdminUserResponse updateStatus(UUID targetUserId, AccountStatus newStatus, UUID actingAdminId) {
        if (newStatus == AccountStatus.PENDING_VERIFICATION) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Không thể đặt trạng thái PENDING_VERIFICATION");
        }
        if (targetUserId.equals(actingAdminId)) {
            throw new BusinessException(ErrorCode.CANNOT_MODIFY_SELF, "Admin cannot change their own account status");
        }
        User user = users.findById(targetUserId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "User not found"));
        if (user.isRootAdmin()) {
            throw new BusinessException(ErrorCode.ROOT_ADMIN_PROTECTED, "Không thể thay đổi trạng thái tài khoản Root Admin");
        }
        if (user.getRole() == UserRole.ADMIN) {
            User acting = users.findById(actingAdminId)
                    .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Acting admin not found"));
            if (!acting.isRootAdmin()) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "Chỉ Root Admin mới có quyền khóa/mở khóa tài khoản Quản trị viên");
            }
        }
        user.setAccountStatus(newStatus);
        if (newStatus != AccountStatus.ACTIVE) {
            tokenRevocation.revokeAllAccessTokens(user.getId());
            refreshTokens.revokeAllForUser(user.getId());
        } else {
            user.setDormantAt(null);
        }
        return toResponse(users.save(user));
    }

    private AdminUserResponse toResponse(User user) {
        String fullName = userProfiles.findById(user.getId()).map(UserProfile::getFullName).orElse(null);
        return new AdminUserResponse(user.getId(), user.getEmail(), user.getRole(), user.getAccountStatus(),
                user.isRootAdmin(), fullName, user.getCreatedAt());
    }
}
