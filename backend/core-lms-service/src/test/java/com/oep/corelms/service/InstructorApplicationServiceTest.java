package com.oep.corelms.service;

import com.oep.corelms.dto.instructor.InstructorApplicationRequest;
import com.oep.corelms.dto.instructor.InstructorApplicationResponse;
import com.oep.corelms.dto.instructor.InstructorApplicationStatsResponse;
import com.oep.corelms.dto.instructor.RejectApplicationRequest;
import com.oep.corelms.repository.AuthIdentityRepository;
import com.oep.corelms.repository.InstructorApplicationRepository;
import com.oep.corelms.repository.UserProfileRepository;
import com.oep.corelms.repository.UserRepository;
import com.oep.coremodel.constant.MessagingConstants;
import com.oep.coremodel.entity.identity.AuthIdentity;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.registration.InstructorApplication;
import com.oep.coremodel.enums.InstructorApplicationStatus;
import com.oep.coremodel.enums.UserRole;
import com.oep.coremodel.event.InstructorApplicationApprovedEvent;
import com.oep.coremodel.event.InstructorApplicationRejectedEvent;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InstructorApplicationServiceTest {

    @Mock private InstructorApplicationRepository applicationRepository;
    @Mock private UserRepository userRepository;
    @Mock private UserProfileRepository userProfileRepository;
    @Mock private AuthIdentityRepository authIdentityRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private RabbitTemplate rabbitTemplate;

    @InjectMocks
    private InstructorApplicationService service;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "loginUrl", "http://localhost:5173/login");
    }

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void submitApplication_validatesDuplicatesAndSavesNormalizedApplication() {
        InstructorApplicationRequest req = new InstructorApplicationRequest(
                "  Teacher@VNU.edu.vn ", "  Nguyen Thay  ", " 0912345678 ",
                " ", "Lecturer", "AI & SE", 5, "Bio", "   ");

        when(userRepository.findByEmail("teacher@vnu.edu.vn")).thenReturn(Optional.of(new User()));
        assertThatThrownBy(() -> service.submitApplication(req))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.EMAIL_TAKEN);

        when(userRepository.findByEmail("teacher@vnu.edu.vn")).thenReturn(Optional.empty());
        when(applicationRepository.existsByEmailIgnoreCaseAndStatus("teacher@vnu.edu.vn", InstructorApplicationStatus.PENDING))
                .thenReturn(true);
        assertThatThrownBy(() -> service.submitApplication(req))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.APPLICATION_ALREADY_PENDING);

        when(applicationRepository.existsByEmailIgnoreCaseAndStatus("teacher@vnu.edu.vn", InstructorApplicationStatus.PENDING))
                .thenReturn(false);
        when(applicationRepository.save(any(InstructorApplication.class))).thenAnswer(inv -> {
            InstructorApplication app = inv.getArgument(0);
            app.setId(UUID.randomUUID());
            return app;
        });

        InstructorApplicationResponse resp = service.submitApplication(req);
        assertThat(resp.email()).isEqualTo("teacher@vnu.edu.vn");
        assertThat(resp.organization()).isNull();
        assertThat(resp.motivation()).isNull();
        assertThat(resp.status()).isEqualTo(InstructorApplicationStatus.PENDING);
    }

    @Test
    void getApplicationsStatsAndDetail_coverQueryMethods() {
        InstructorApplication app = new InstructorApplication();
        app.setId(UUID.randomUUID());
        app.setEmail("inst@vnu.edu.vn");
        app.setFullName("Inst");
        app.setStatus(InstructorApplicationStatus.PENDING);

        PageRequest pr = PageRequest.of(0, 8);
        when(applicationRepository.findAllWithFilter(InstructorApplicationStatus.PENDING, "%inst%", pr))
                .thenReturn(new PageImpl<>(List.of(app), pr, 1));
        Page<InstructorApplicationResponse> page = service.getApplications(InstructorApplicationStatus.PENDING, " Inst ", pr);
        assertThat(page.getTotalElements()).isEqualTo(1);

        when(applicationRepository.count()).thenReturn(10L);
        when(applicationRepository.countByStatus(InstructorApplicationStatus.PENDING)).thenReturn(4L);
        when(applicationRepository.countByStatus(InstructorApplicationStatus.APPROVED)).thenReturn(5L);
        when(applicationRepository.countByStatus(InstructorApplicationStatus.REJECTED)).thenReturn(1L);
        InstructorApplicationStatsResponse stats = service.getApplicationStats();
        assertThat(stats.total()).isEqualTo(10L);
        assertThat(stats.pending()).isEqualTo(4L);

        when(applicationRepository.findById(app.getId())).thenReturn(Optional.of(app));
        assertThat(service.getApplicationDetail(app.getId()).email()).isEqualTo("inst@vnu.edu.vn");

        UUID missing = UUID.randomUUID();
        when(applicationRepository.findById(missing)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getApplicationDetail(missing))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.NOT_FOUND);
    }

    @Test
    void approveApplication_withActiveTransactionSynchronization_createsUserAndPublishesAfterCommit() {
        UUID appId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        InstructorApplication app = new InstructorApplication();
        app.setId(appId);
        app.setEmail("newinst@vnu.edu.vn");
        app.setFullName("Dr. Tran");
        app.setStatus(InstructorApplicationStatus.PENDING);

        User admin = new User();
        admin.setId(adminId);

        when(applicationRepository.findById(appId)).thenReturn(Optional.of(app));
        when(userRepository.findByEmail("newinst@vnu.edu.vn")).thenReturn(Optional.empty());
        when(userRepository.findById(adminId)).thenReturn(Optional.of(admin));
        when(passwordEncoder.encode(any())).thenReturn("hashed-temp-pwd");
        when(userRepository.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            u.setId(UUID.randomUUID());
            return u;
        });

        TransactionSynchronizationManager.initSynchronization();
        Map<String, Object> result = service.approveApplication(appId, adminId);

        assertThat(result.get("role")).isEqualTo(UserRole.INSTRUCTOR.name());
        assertThat(result.get("status")).isEqualTo(InstructorApplicationStatus.APPROVED.name());

        ArgumentCaptor<AuthIdentity> identityCaptor = ArgumentCaptor.forClass(AuthIdentity.class);
        verify(authIdentityRepository).save(identityCaptor.capture());
        assertThat(identityCaptor.getValue().isMustChangePassword()).isTrue();

        for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
            sync.afterCommit();
        }
        verify(rabbitTemplate).convertAndSend(eq(MessagingConstants.EXCHANGE),
                eq(MessagingConstants.RK_INSTRUCTOR_APPROVED), any(InstructorApplicationApprovedEvent.class));
    }

    @Test
    void approveAndRejectApplication_errorBranchesAndBrokerFailureResilience() {
        UUID appId = UUID.randomUUID();
        InstructorApplication reviewed = new InstructorApplication();
        reviewed.setId(appId);
        reviewed.setStatus(InstructorApplicationStatus.APPROVED);
        when(applicationRepository.findById(appId)).thenReturn(Optional.of(reviewed));

        assertThatThrownBy(() -> service.approveApplication(appId, null))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.APPLICATION_ALREADY_REVIEWED);

        assertThatThrownBy(() -> service.rejectApplication(appId, null, new RejectApplicationRequest("Ly do tu choi")))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.APPLICATION_ALREADY_REVIEWED);

        // Reject happy path even when RabbitMQ throws exception
        reviewed.setStatus(InstructorApplicationStatus.PENDING);
        reviewed.setEmail("cand@vnu.edu.vn");
        reviewed.setFullName("Candidate");
        when(applicationRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        doThrow(new RuntimeException("Broker down")).when(rabbitTemplate)
                .convertAndSend(eq(MessagingConstants.EXCHANGE), eq(MessagingConstants.RK_INSTRUCTOR_REJECTED), any(InstructorApplicationRejectedEvent.class));

        InstructorApplicationResponse rejected = service.rejectApplication(
                appId, null, new RejectApplicationRequest("  Chua du kinh nghiem  "));
        assertThat(rejected.status()).isEqualTo(InstructorApplicationStatus.REJECTED);
        assertThat(rejected.rejectionReason()).isEqualTo("Chua du kinh nghiem");
    }
}
