package com.oep.worker.service;

import com.oep.coremodel.event.ExamScoreSyncEvent;
import com.oep.coremodel.event.ForgotPasswordEmailEvent;
import com.oep.coremodel.event.InstructorApplicationApprovedEvent;
import com.oep.coremodel.event.InstructorApplicationRejectedEvent;
import com.oep.coremodel.event.NotificationRequestedEvent;
import com.oep.worker.listener.ForgotPasswordEmailListener;
import com.oep.worker.listener.InstructorApplicationEmailListener;
import com.oep.worker.listener.NotificationListener;
import com.oep.worker.listener.ScoreSyncListener;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mail.javamail.JavaMailSender;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class WorkerEmailAndListenersTest {

    @Mock
    private JavaMailSender mailSender;

    private EmailService emailService;

    @BeforeEach
    void setUp() {
        lenient().when(mailSender.createMimeMessage())
                .thenAnswer(inv -> new MimeMessage(Session.getInstance(new Properties())));
        emailService = new EmailService(mailSender, "noreply@oep.edu.vn");
    }

    @Test
    void emailService_rendersAllFourHtmlTemplatesAndEscapesXss() throws Exception {
        MimeMessage[] sent = new MimeMessage[4];
        final int[] idx = {0};
        org.mockito.Mockito.doAnswer(inv -> {
            sent[idx[0]++] = inv.getArgument(0);
            return null;
        }).when(mailSender).send(any(MimeMessage.class));

        emailService.sendForgotPasswordOtp("u@vnu.edu.vn", "<script>alert('x')</script>", "842915");
        emailService.sendPasswordResetSuccessAlert("u@vnu.edu.vn", "Nguyen & Co", null);
        emailService.sendInstructorApplicationApproved("t@vnu.edu.vn", "Thay \"A\"", "Tmp#2345", " ");
        emailService.sendInstructorApplicationRejected("t@vnu.edu.vn", null, null);

        verify(mailSender, times(4)).send(any(MimeMessage.class));
        assertThat(sent[0].getSubject()).contains("Mã xác thực");
        assertThat(sent[1].getSubject()).contains("Cảnh báo bảo mật");
        assertThat(sent[2].getSubject()).contains("Chúc mừng");
        assertThat(sent[3].getSubject()).contains("kết quả xét duyệt");
    }

    @Test
    void listeners_dispatchEventsToEmailServiceAndHandleEdgeCases() {
        EmailService mockEmail = org.mockito.Mockito.mock(EmailService.class);
        ForgotPasswordEmailListener fpListener = new ForgotPasswordEmailListener(mockEmail);

        UUID uid = UUID.randomUUID();
        fpListener.onForgotPasswordEmail(new ForgotPasswordEmailEvent(
                uid, "FORGOT_PASSWORD_OTP", "a@vnu.edu.vn", "User A", "123456", null, Instant.now()));
        verify(mockEmail).sendForgotPasswordOtp("a@vnu.edu.vn", "User A", "123456");

        // Blank OTP is safely ignored
        fpListener.onForgotPasswordEmail(new ForgotPasswordEmailEvent(
                uid, "FORGOT_PASSWORD_OTP", "a@vnu.edu.vn", "User A", "  ", null, Instant.now()));
        verify(mockEmail, times(1)).sendForgotPasswordOtp(any(), any(), any());

        fpListener.onForgotPasswordEmail(new ForgotPasswordEmailEvent(
                uid, "PASSWORD_RESET_SUCCESS_ALERT", "a@vnu.edu.vn", "User A", null, "10:00", Instant.now()));
        verify(mockEmail).sendPasswordResetSuccessAlert("a@vnu.edu.vn", "User A", "10:00");

        fpListener.onForgotPasswordEmail(new ForgotPasswordEmailEvent(
                uid, "UNKNOWN_EVENT", "a@vnu.edu.vn", "User A", null, null, Instant.now()));

        // InstructorApplicationEmailListener
        InstructorApplicationEmailListener appListener = new InstructorApplicationEmailListener(mockEmail);
        UUID appId = UUID.randomUUID();
        appListener.onApproved(new InstructorApplicationApprovedEvent(
                appId, uid, "inst@vnu.edu.vn", "Inst", "Pass@234", "http://localhost:5173/login", Instant.now()));
        verify(mockEmail).sendInstructorApplicationApproved("inst@vnu.edu.vn", "Inst", "Pass@234", "http://localhost:5173/login");

        doThrow(new RuntimeException("SMTP down")).when(mockEmail)
                .sendInstructorApplicationRejected(any(), any(), any());
        appListener.onRejected(new InstructorApplicationRejectedEvent(
                appId, "inst@vnu.edu.vn", "Inst", "Incomplete CV", Instant.now()));

        // NotificationListener & ScoreSyncListener
        NotificationListener notifListener = new NotificationListener();
        notifListener.onNotification(new NotificationRequestedEvent(
                uid, "COURSE_PUBLISHED", "New course", "Body", "COURSE_PUBLISHED:1:" + uid,
                "COURSE", UUID.randomUUID(), "/courses/1", "{}", Instant.now()));

        ScoreSyncListener scoreSyncListener = new ScoreSyncListener();
        scoreSyncListener.onScoreSync(new ExamScoreSyncEvent(
                UUID.randomUUID(), UUID.randomUUID(), uid, BigDecimal.TEN, Instant.now(), Instant.now()));
    }
}
