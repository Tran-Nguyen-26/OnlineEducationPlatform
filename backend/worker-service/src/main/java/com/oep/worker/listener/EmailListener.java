package com.oep.worker.listener;

import com.oep.coremodel.constant.MessagingConstants;
import com.oep.coremodel.event.NotificationRequestedEvent;
import com.oep.worker.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/** Consumes async email tasks with 3x exponential backoff and DLQ isolation (BUG-05, WK-06). */
@Component
@RequiredArgsConstructor
public class EmailListener {

    private final EmailSender emailSender;
    private final UserRepository users;

    @RabbitListener(queues = MessagingConstants.QUEUE_EMAIL, containerFactory = "emailListenerFactory")
    public void onEmail(NotificationRequestedEvent event) {
        users.findById(event.userId()).ifPresent(user ->
                emailSender.send(user, event.eventType(), event.title(), event.message()));
    }
}
