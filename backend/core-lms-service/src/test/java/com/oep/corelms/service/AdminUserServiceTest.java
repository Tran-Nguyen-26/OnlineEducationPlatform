package com.oep.corelms.service;

import com.oep.corelms.dto.admin.AdminUserDetailResponse;
import com.oep.corelms.dto.admin.AdminUserItemResponse;
import com.oep.corelms.dto.admin.AdminUserStatsResponse;
import com.oep.corelms.repository.UserProfileRepository;
import com.oep.corelms.repository.UserRepository;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.identity.UserProfile;
import com.oep.coremodel.enums.AccountStatus;
import com.oep.coremodel.enums.UserRole;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminUserServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private UserProfileRepository userProfileRepository;

    @InjectMocks
    private AdminUserService adminUserService;

    private User buildUser(UUID id, String email, UserRole role, AccountStatus status) {
        User user = new User();
        user.setId(id);
        user.setEmail(email);
        user.setRole(role);
        user.setAccountStatus(status);
        return user;
    }

    @Test
    void getUsers_withSearchAndFilters_returnsMappedPage() {
        UUID userId = UUID.randomUUID();
        User user = buildUser(userId, "student@vnu.edu.vn", UserRole.STUDENT, AccountStatus.ACTIVE);
        UserProfile profile = new UserProfile();
        profile.setUser(user);
        profile.setFullName("Nguyen Van A");
        profile.setPhone("0912345678");
        profile.setOrganization("VNU");

        Pageable pageable = PageRequest.of(0, 8);
        List<Object[]> rows = Collections.singletonList(new Object[]{user, profile});
        when(userRepository.findUsersWithProfile("%nguyen%", UserRole.STUDENT, AccountStatus.ACTIVE, pageable))
                .thenReturn(new PageImpl<>(rows, pageable, 1));

        Page<AdminUserItemResponse> result = adminUserService.getUsers(
                "  Nguyen  ", UserRole.STUDENT, AccountStatus.ACTIVE, pageable);

        assertThat(result.getTotalElements()).isEqualTo(1);
        assertThat(result.getContent().get(0).fullName()).isEqualTo("Nguyen Van A");
        assertThat(result.getContent().get(0).email()).isEqualTo("student@vnu.edu.vn");
    }

    @Test
    void getUsers_withBlankSearchAndNullProfile_fallsBackToEmail() {
        UUID userId = UUID.randomUUID();
        User user = buildUser(userId, "noprofile@vnu.edu.vn", UserRole.STUDENT, AccountStatus.ACTIVE);
        Pageable pageable = PageRequest.of(0, 8);
        List<Object[]> rows = Collections.singletonList(new Object[]{user, null});
        when(userRepository.findUsersWithProfile(null, null, null, pageable))
                .thenReturn(new PageImpl<>(rows, pageable, 1));

        Page<AdminUserItemResponse> result = adminUserService.getUsers("   ", null, null, pageable);

        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getContent().get(0).fullName()).isEqualTo("noprofile@vnu.edu.vn");
    }

    @Test
    void getUserStats_combinesLockedAndDisabledCounts() {
        when(userRepository.count()).thenReturn(25L);
        when(userRepository.countByAccountStatus(AccountStatus.ACTIVE)).thenReturn(20L);
        when(userRepository.countByAccountStatus(AccountStatus.LOCKED)).thenReturn(3L);
        when(userRepository.countByAccountStatus(AccountStatus.DISABLED)).thenReturn(2L);

        AdminUserStatsResponse stats = adminUserService.getUserStats();

        assertThat(stats.totalUsers()).isEqualTo(25L);
        assertThat(stats.activeUsers()).isEqualTo(20L);
        assertThat(stats.lockedUsers()).isEqualTo(5L);
    }

    @Test
    void getUserDetail_existingUser_returnsDetail() {
        UUID userId = UUID.randomUUID();
        User user = buildUser(userId, "inst@vnu.edu.vn", UserRole.INSTRUCTOR, AccountStatus.ACTIVE);
        UserProfile profile = new UserProfile();
        profile.setFullName("Tran Thi B");
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(userProfileRepository.findById(userId)).thenReturn(Optional.of(profile));

        AdminUserDetailResponse detail = adminUserService.getUserDetail(userId);

        assertThat(detail.id()).isEqualTo(userId);
        assertThat(detail.fullName()).isEqualTo("Tran Thi B");
    }

    @Test
    void getUserDetail_missingUser_throwsNotFound() {
        UUID userId = UUID.randomUUID();
        when(userRepository.findById(userId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> adminUserService.getUserDetail(userId))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.NOT_FOUND);
    }

    @Test
    void updateUserStatus_lockStudent_succeeds() {
        UUID adminId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        User student = buildUser(studentId, "s@vnu.edu.vn", UserRole.STUDENT, AccountStatus.ACTIVE);
        when(userRepository.findById(studentId)).thenReturn(Optional.of(student));
        when(userRepository.save(student)).thenReturn(student);
        when(userProfileRepository.findById(studentId)).thenReturn(Optional.empty());

        AdminUserDetailResponse updated = adminUserService.updateUserStatus(
                studentId, AccountStatus.LOCKED, "Spam", adminId);

        assertThat(updated.accountStatus()).isEqualTo(AccountStatus.LOCKED);
        verify(userRepository).save(student);
    }

    @Test
    void updateUserStatus_adminLocksSelf_throwsForbidden() {
        UUID adminId = UUID.randomUUID();
        User admin = buildUser(adminId, "admin@vnu.edu.vn", UserRole.ADMIN, AccountStatus.ACTIVE);
        when(userRepository.findById(adminId)).thenReturn(Optional.of(admin));

        assertThatThrownBy(() -> adminUserService.updateUserStatus(
                adminId, AccountStatus.LOCKED, "Test", adminId))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
        verify(userRepository, never()).save(any());
    }

    @Test
    void updateUserStatus_adminLocksAnotherAdmin_throwsForbidden() {
        UUID adminId = UUID.randomUUID();
        UUID otherAdminId = UUID.randomUUID();
        User otherAdmin = buildUser(otherAdminId, "admin2@vnu.edu.vn", UserRole.ADMIN, AccountStatus.ACTIVE);
        when(userRepository.findById(otherAdminId)).thenReturn(Optional.of(otherAdmin));

        assertThatThrownBy(() -> adminUserService.updateUserStatus(
                otherAdminId, AccountStatus.DISABLED, "Disable other admin", adminId))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
        verify(userRepository, never()).save(any());
    }
}
