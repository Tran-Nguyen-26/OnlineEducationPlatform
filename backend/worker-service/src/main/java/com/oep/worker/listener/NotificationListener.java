package com.oep.worker.listener;

import com.oep.coremodel.constant.MessagingConstants;
import com.oep.coremodel.entity.notification.Notification;
import com.oep.coremodel.event.NotificationCategory;
import com.oep.coremodel.event.NotificationRequestedEvent;
import com.oep.worker.repository.NotificationPreferenceRepository;
import com.oep.worker.repository.NotificationRepository;
import com.oep.worker.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationListener {

    private final NotificationRepository notifications;
    private final UserRepository users;
    private final NotificationPreferenceRepository preferences;
    private final RabbitTemplate rabbit;
    private final PlatformTransactionManager txManager;

    /**
     * Persists the in-app notification in its own short REQUIRES_NEW transaction (preventing UnexpectedRollbackException
     * on concurrent dedupeKey races), then dispatches email asynchronously to {@code oep.worker.email} (WK-05, WK-06).
     */
    @RabbitListener(queues = MessagingConstants.QUEUE_NOTIFICATION)
    public void onNotification(NotificationRequestedEvent event) {
        if (notifications.existsByDedupeKey(event.dedupeKey())) {
            log.info("Duplicate notification delivery ignored: {}", event.dedupeKey());
            return;
        }
        String category = NotificationCategory.of(event.eventType());
        var pref = category == null ? null : preferences.findByUser_IdAndEventType(event.userId(), category).orElse(null);
        boolean inAppEnabled = pref == null || pref.isInAppEnabled();
        boolean emailEnabled = pref == null || pref.isEmailEnabled();
        if (!inAppEnabled && !emailEnabled) {
            log.info("Notification {} skipped: user switched off category {}", event.dedupeKey(), category);
            return;
        }

        if (inAppEnabled) {
            TransactionTemplate reqNew = new TransactionTemplate(txManager);
            reqNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            try {
                reqNew.executeWithoutResult(status -> {
                    Notification notification = new Notification();
                    notification.setUser(users.getReferenceById(event.userId()));
                    notification.setEventType(event.eventType());
                    notification.setTitle(event.title());
                    notification.setMessage(event.message());
                    notification.setDedupeKey(event.dedupeKey());
                    notification.setTargetType(event.targetType());
                    notification.setTargetId(event.targetId());
                    notifications.saveAndFlush(notification);
                });
            } catch (DataIntegrityViolationException e) {
                log.info("Duplicate notification delivery (race) ignored: {}", event.dedupeKey());
                return;
            }
        }

        if (emailEnabled) {
            rabbit.convertAndSend(MessagingConstants.EXCHANGE, MessagingConstants.RK_EMAIL, event);
        }
    }
}
