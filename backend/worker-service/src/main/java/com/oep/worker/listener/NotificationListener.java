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

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.data.redis.core.StringRedisTemplate redis;

    private final java.util.Set<String> localDispatchedEmails =
            java.util.Collections.synchronizedSet(java.util.Collections.newSetFromMap(
                    new java.util.LinkedHashMap<String, Boolean>(16, 0.75f, true) {
                        @Override
                        protected boolean removeEldestEntry(java.util.Map.Entry<String, Boolean> eldest) {
                            return size() > 10_000;
                        }
                    }));

    /**
     * Persists the in-app notification in its own short REQUIRES_NEW transaction (preventing UnexpectedRollbackException
     * on concurrent dedupeKey races), then dispatches email asynchronously to {@code oep.worker.email} (WK-05, WK-06).
     * Tracks email dispatch separately from in-app dedupe so a transient broker failure on retry does not drop email.
     */
    @RabbitListener(queues = MessagingConstants.QUEUE_NOTIFICATION)
    public void onNotification(NotificationRequestedEvent event) {
        String category = NotificationCategory.of(event.eventType());
        var pref = category == null ? null : preferences.findByUser_IdAndEventType(event.userId(), category).orElse(null);
        boolean inAppEnabled = pref == null || pref.isInAppEnabled();
        boolean emailEnabled = pref == null || pref.isEmailEnabled();
        if (!inAppEnabled && !emailEnabled) {
            log.info("Notification {} skipped: user switched off category {}", event.dedupeKey(), category);
            return;
        }

        boolean alreadyPersisted = notifications.existsByDedupeKey(event.dedupeKey());
        if (inAppEnabled && !alreadyPersisted) {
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

        if (emailEnabled && !isEmailAlreadyDispatched(event.dedupeKey())) {
            rabbit.convertAndSend(MessagingConstants.EXCHANGE, MessagingConstants.RK_EMAIL, event);
            markEmailDispatched(event.dedupeKey());
        } else if (alreadyPersisted) {
            log.info("Duplicate notification delivery ignored: {}", event.dedupeKey());
        }
    }

    private boolean isEmailAlreadyDispatched(String dedupeKey) {
        if (dedupeKey == null) return false;
        if (redis != null) {
            try {
                return Boolean.TRUE.equals(redis.hasKey("oep:email-dispatched:" + dedupeKey));
            } catch (RuntimeException ignored) {
                // fall through to local best-effort check
            }
        }
        return localDispatchedEmails.contains(dedupeKey);
    }

    private void markEmailDispatched(String dedupeKey) {
        if (dedupeKey == null) return;
        if (localDispatchedEmails.size() > 10_000) {
            localDispatchedEmails.clear();
        }
        localDispatchedEmails.add(dedupeKey);
        if (redis != null) {
            try {
                redis.opsForValue().set("oep:email-dispatched:" + dedupeKey, "1", java.time.Duration.ofHours(24));
            } catch (RuntimeException ignored) {
                // best effort
            }
        }
    }
}
