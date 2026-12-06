package com.oep.worker;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.oep.coremodel.constant.MessagingConstants;
import com.oep.coremodel.entity.course.LessonContent;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.notification.EmailNotificationEvent;
import com.oep.coremodel.entity.system.OutboxEvent;
import com.oep.coremodel.enums.NotificationDeliveryStatus;
import com.oep.coremodel.enums.OutboxStatus;
import com.oep.coremodel.enums.TranscodeStatus;
import com.oep.coremodel.event.NotificationRequestedEvent;
import com.oep.coremodel.event.VideoTranscodeRequestedEvent;
import com.oep.worker.listener.EmailSender;
import com.oep.worker.listener.NotificationListener;
import com.oep.worker.outbox.OutboxRelay;
import com.oep.worker.repository.EmailNotificationEventRepository;
import com.oep.worker.repository.LessonContentRepository;
import com.oep.worker.repository.NotificationPreferenceRepository;
import com.oep.worker.repository.NotificationRepository;
import com.oep.worker.repository.OutboxEventRepository;
import com.oep.worker.repository.UserRepository;
import com.oep.worker.video.TranscodeListener;
import com.oep.worker.video.VideoTranscoder;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class Wave0WorkerHardeningTest {

    private static PlatformTransactionManager stubTxManager() {
        return new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {
            }

            @Override
            public void rollback(TransactionStatus status) {
            }
        };
    }

    @Test
    void outboxRelayDoesNotMarkProcessedWhenReturnedUnroutableAndBreaksBatch() {
        OutboxEventRepository repo = mock(OutboxEventRepository.class);
        RabbitTemplate rabbit = mock(RabbitTemplate.class);
        TransactionTemplate tx = new TransactionTemplate(stubTxManager());
        OutboxRelay relay = new OutboxRelay(repo, rabbit, new SimpleMeterRegistry(), new ObjectMapper(), tx);

        UUID id1 = UUID.randomUUID();
        UUID id2 = UUID.randomUUID();
        OutboxEvent e1 = new OutboxEvent();
        ReflectionTestUtils.setField(e1, "id", id1);
        e1.setStatus(OutboxStatus.PENDING);
        e1.setEventType("unknown.routing.key");
        e1.setPayload("{\"ok\":true}");

        OutboxEvent e2 = new OutboxEvent();
        ReflectionTestUtils.setField(e2, "id", id2);
        e2.setStatus(OutboxStatus.PENDING);
        e2.setEventType(MessagingConstants.RK_NOTIFICATION);
        e2.setPayload("{\"ok\":true}");

        when(repo.lockDueBatch(100)).thenReturn(List.of(e1, e2));
        when(repo.findById(id1)).thenReturn(Optional.of(e1));
        when(repo.findById(id2)).thenReturn(Optional.of(e2));

        doAnswer(inv -> {
            CorrelationData cd = inv.getArgument(3);
            cd.setReturned(new ReturnedMessage(
                    new Message("{}".getBytes(StandardCharsets.UTF_8)),
                    312, "NO_ROUTE", MessagingConstants.EXCHANGE, "unknown.routing.key"
            ));
            cd.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbit).send(eq(MessagingConstants.EXCHANGE), eq("unknown.routing.key"), any(Message.class), any(CorrelationData.class));

        relay.relay();

        assertThat(e1.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(e1.getRetryCount()).isEqualTo(1);
        assertThat(e1.getLastError()).contains("Unroutable outbox event");
        verify(rabbit, times(1)).send(any(String.class), any(String.class), any(Message.class), any(CorrelationData.class));
        verify(repo, never()).findById(id2);
    }

    @Test
    void notificationListenerHandlesDedupeRaceInRequiresNewWithoutUnexpectedRollback() {
        NotificationRepository notifications = mock(NotificationRepository.class);
        UserRepository users = mock(UserRepository.class);
        NotificationPreferenceRepository preferences = mock(NotificationPreferenceRepository.class);
        RabbitTemplate rabbit = mock(RabbitTemplate.class);
        PlatformTransactionManager txManager = stubTxManager();

        NotificationListener listener = new NotificationListener(notifications, users, preferences, rabbit, txManager);
        UUID userId = UUID.randomUUID();
        NotificationRequestedEvent event = new NotificationRequestedEvent(
                userId, "GRADE_PUBLISHED", "Title", "Body", "dedupe-1", "ASSIGNMENT", UUID.randomUUID(), java.time.Instant.now()
        );

        when(notifications.existsByDedupeKey("dedupe-1")).thenReturn(false);
        when(preferences.findByUser_IdAndEventType(eq(userId), any())).thenReturn(Optional.empty());
        when(users.getReferenceById(userId)).thenReturn(new User());
        when(notifications.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("duplicate key"));

        listener.onNotification(event);

        verify(rabbit, never()).convertAndSend(any(String.class), any(String.class), any(Object.class));
    }

    @Test
    void emailSenderPersistsFailedAttemptAndRethrowsForRetryDlq() {
        JavaMailSender mailSender = mock(JavaMailSender.class);
        EmailNotificationEventRepository events = mock(EmailNotificationEventRepository.class);
        EmailSender sender = new EmailSender(mailSender, events);
        ReflectionTestUtils.setField(sender, "enabled", true);
        ReflectionTestUtils.setField(sender, "from", "no-reply@oep.local");

        User user = new User();
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        user.setEmail("student@oep.local");

        doThrow(new MailSendException("SMTP down")).when(mailSender).send(any(SimpleMailMessage.class));

        assertThatThrownBy(() -> sender.send(user, "GRADE_PUBLISHED", "Subj", "Body"))
                .isInstanceOf(MailSendException.class);

        verify(events).save(org.mockito.ArgumentMatchers.argThat((EmailNotificationEvent ev) ->
                ev.getStatus() == NotificationDeliveryStatus.FAILED && ev.getRetryCount() == 1));
    }

    @Test
    void transcodeListenerRethrowsTransientSdkExceptionAndAcksTerminalMediaError() throws Exception {
        S3Client s3 = mock(S3Client.class);
        VideoTranscoder transcoder = mock(VideoTranscoder.class);
        LessonContentRepository contents = mock(LessonContentRepository.class);
        TransactionTemplate tx = new TransactionTemplate(stubTxManager());

        TranscodeListener listener = new TranscodeListener(s3, transcoder, contents, tx);
        ReflectionTestUtils.setField(listener, "bucket", "oep-content");

        UUID contentId = UUID.randomUUID();
        LessonContent content = new LessonContent();
        when(contents.findById(contentId)).thenReturn(Optional.of(content));

        // 1. Transient S3 error must be rethrown so RabbitMQ retries / sends to DLQ
        when(s3.getObject(any(GetObjectRequest.class))).thenThrow(SdkClientException.create("S3 timeout"));
        assertThatThrownBy(() -> listener.onTranscodeRequested(
                new VideoTranscodeRequestedEvent(contentId, "raw/video.mp4", java.time.Instant.now())))
                .isInstanceOf(SdkClientException.class);
        assertThat(content.getTranscodeStatus()).isEqualTo(TranscodeStatus.FAILED);

        // 2. Terminal media error (ffmpeg failure / corrupt file) marks FAILED and ACKs (does not throw)
        when(s3.getObject(any(GetObjectRequest.class))).thenReturn(
                new ResponseInputStream<>(GetObjectResponse.builder().build(),
                        new ByteArrayInputStream("bad".getBytes(StandardCharsets.UTF_8))));
        doThrow(new IOException("ffmpeg exited 1")).when(transcoder).toHls(any(), any());

        listener.onTranscodeRequested(new VideoTranscodeRequestedEvent(contentId, "raw/corrupt.mp4", java.time.Instant.now()));
        assertThat(content.getTranscodeStatus()).isEqualTo(TranscodeStatus.FAILED);
    }
}
