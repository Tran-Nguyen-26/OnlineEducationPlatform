package com.oep.corelms;

import com.oep.corelms.config.MinioBucketInitializer;
import com.oep.corelms.dto.admin.CreateAdminRequest;
import com.oep.corelms.dto.auth.RegisterRequest;
import com.oep.corelms.repository.UserRepository;
import com.oep.corelms.service.AdminUserService;
import com.oep.corelms.service.AuthService;
import com.oep.corelms.service.DataPrivacyService;
import com.oep.coremodel.enums.AccountStatus;
import com.oep.coremodel.enums.UserRole;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "oep.storage.endpoint=http://localhost:9000",
        "oep.storage.access-key=oep",
        "oep.storage.secret-key=oep_secret",
        "oep.storage.bucket=oep-content",
        "spring.rabbitmq.listener.simple.auto-startup=false"
})
@Testcontainers(disabledWithoutDocker = true)
class Wave1RootAdminTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.14");

    @MockBean
    private MinioBucketInitializer minioBucketInitializer;

    @DynamicPropertySource
    static void dbProps(DynamicPropertyRegistry registry) {
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        registry.add("oep.datasource.primary.jdbc-url", POSTGRES::getJdbcUrl);
        registry.add("oep.datasource.primary.username", POSTGRES::getUsername);
        registry.add("oep.datasource.primary.password", POSTGRES::getPassword);
        registry.add("oep.datasource.replica.jdbc-url", POSTGRES::getJdbcUrl);
        registry.add("oep.datasource.replica.username", POSTGRES::getUsername);
        registry.add("oep.datasource.replica.password", POSTGRES::getPassword);
    }

    @Autowired UserRepository users;
    @Autowired AdminUserService adminUserService;
    @Autowired DataPrivacyService dataPrivacyService;
    @Autowired AuthService authService;

    @Test
    void rootAdminIsSeededProtectedAndExclusiveAdminProvisioner() {
        var root = users.findAll().stream()
                .filter(u -> u.getRole() == UserRole.ADMIN && u.isRootAdmin())
                .findFirst().orElseThrow();

        // Root Admin creates an ordinary ADMIN
        String subEmail = "subadmin-" + UUID.randomUUID().toString().substring(0, 8) + "@oep.local";
        var created = adminUserService.createAdmin(new CreateAdminRequest(subEmail, "Sub Admin"), root.getId());
        var subAdmin = users.findById(created.userId()).orElseThrow();
        assertEquals(UserRole.ADMIN, subAdmin.getRole());
        assertFalse(subAdmin.isRootAdmin());
        assertNotNull(subAdmin.getEmailVerifiedAt());

        // Ordinary ADMIN cannot create another ADMIN
        var createDenied = assertThrows(BusinessException.class,
                () -> adminUserService.createAdmin(new CreateAdminRequest("denied@oep.local", "Denied"), subAdmin.getId()));
        assertEquals(ErrorCode.FORBIDDEN, createDenied.getCode());

        // Ordinary ADMIN cannot disable or anonymize Root Admin
        var disableRoot = assertThrows(BusinessException.class,
                () -> adminUserService.updateStatus(root.getId(), AccountStatus.DISABLED, subAdmin.getId()));
        assertEquals(ErrorCode.ROOT_ADMIN_PROTECTED, disableRoot.getCode());

        var anonRoot = assertThrows(BusinessException.class,
                () -> dataPrivacyService.anonymize(root.getId(), subAdmin.getId()));
        assertEquals(ErrorCode.ROOT_ADMIN_PROTECTED, anonRoot.getCode());

        // Ordinary ADMIN cannot disable another ADMIN
        String sub2Email = "subadmin2-" + UUID.randomUUID().toString().substring(0, 8) + "@oep.local";
        var sub2 = adminUserService.createAdmin(new CreateAdminRequest(sub2Email, "Sub Admin 2"), root.getId());
        var toggleDenied = assertThrows(BusinessException.class,
                () -> adminUserService.updateStatus(sub2.userId(), AccountStatus.DISABLED, subAdmin.getId()));
        assertEquals(ErrorCode.FORBIDDEN, toggleDenied.getCode());

        // Root Admin CAN disable & re-enable ordinary ADMIN
        var disabled = adminUserService.updateStatus(sub2.userId(), AccountStatus.DISABLED, root.getId());
        assertEquals(AccountStatus.DISABLED, disabled.accountStatus());
        var active = adminUserService.updateStatus(sub2.userId(), AccountStatus.ACTIVE, root.getId());
        assertEquals(AccountStatus.ACTIVE, active.accountStatus());

        // Root Admin detail includes isRootAdmin=true
        assertTrue(adminUserService.detail(root.getId()).isRootAdmin());
        assertNotNull(authService.me(root.getId()));
        assertTrue(authService.me(root.getId()).isRootAdmin());
        assertFalse(authService.me(subAdmin.getId()).isRootAdmin());
    }
}
