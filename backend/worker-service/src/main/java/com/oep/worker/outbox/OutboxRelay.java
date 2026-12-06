package com.oep.worker.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.oep.coremodel.constant.MessagingConstants;
import com.oep.coremodel.entity.system.OutboxEvent;
import com.oep.coremodel.enums.OutboxStatus;
import com.oep.worker.repository.OutboxEventRepository;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Publishes pending outbox rows to RabbitMQ with per-item short transactions, publisher confirm + return checks
 * so unroutable events never get marked PROCESSED and broker calls never hold a DB connection across 100 items.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OutboxRelay {

    static final int MAX_ATTEMPTS = 10;
    private static final int BATCH = 100;

    private final OutboxEventRepository outbox;
    private final RabbitTemplate rabbit;
    private final io.micrometer.core.instrument.MeterRegistry meters;
    private final ObjectMapper mapper;
    private final TransactionTemplate tx;

    @PostConstruct
    void init() {
        meters.gauge("oep.outbox.pending", outbox, r -> r.countByStatus(OutboxStatus.PENDING));
        meters.gauge("oep.outbox.failed", outbox, r -> r.countByStatus(OutboxStatus.FAILED));
    }

    @Scheduled(fixedDelayString = "${oep.outbox.poll-ms:1000}")
    public void relay() {
        List<UUID> dueIds = tx.execute(s -> outbox.lockDueBatch(BATCH).stream().map(OutboxEvent::getId).toList());
        if (dueIds == null || dueIds.isEmpty()) return;

        int sent = 0;
        for (UUID eventId : dueIds) {
            OutboxEvent e = tx.execute(s -> outbox.findById(eventId).orElse(null));
            if (e == null || e.getStatus() != OutboxStatus.PENDING) continue;
            try {
                Message m = MessageBuilder.withBody(e.getPayload().getBytes(StandardCharsets.UTF_8))
                        .setContentType("application/json")
                        .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                        .setMessageId(messageIdFor(e))
                        .build();
                CorrelationData cd = new CorrelationData(e.getId().toString());
                rabbit.send(MessagingConstants.EXCHANGE, e.getEventType(), m, cd);
                CorrelationData.Confirm confirm = cd.getFuture().get(5, TimeUnit.SECONDS);
                if (confirm == null || !confirm.isAck()) {
                    throw new IllegalStateException("Broker NACKed outbox event: " + (confirm == null ? "null" : confirm.getReason()));
                }
                if (cd.getReturned() != null) {
                    throw new IllegalStateException("Unroutable outbox event (returned: " + cd.getReturned().getReplyText() + ")");
                }
                tx.executeWithoutResult(s -> outbox.findById(eventId).ifPresent(row -> {
                    row.setStatus(OutboxStatus.PROCESSED);
                    row.setProcessedAt(Instant.now());
                    row.setLastError(null);
                    outbox.save(row);
                }));
                meters.counter("oep.outbox.published").increment();
                sent++;
            } catch (Exception ex) {
                tx.executeWithoutResult(s -> outbox.findById(eventId).ifPresent(row -> {
                    int attempts = row.getRetryCount() + 1;
                    row.setRetryCount(attempts);
                    row.setLastError(String.valueOf(ex.getMessage()));
                    if (attempts >= MAX_ATTEMPTS) {
                        row.setStatus(OutboxStatus.FAILED);
                        log.error("Outbox event {} parked as FAILED after {} attempts: {}", row.getId(), attempts, ex.getMessage());
                    } else {
                        row.setNextAttemptAt(Instant.now().plus(Duration.ofSeconds(Math.min(300, 1L << attempts))));
                    }
                    outbox.save(row);
                }));
                if (ex instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                // Stop batch immediately on broker/confirm/timeout failure
                break;
            }
        }
        if (sent > 0) log.debug("Outbox relay published {} event(s)", sent);
    }

    String messageIdFor(OutboxEvent event) {
        if (!MessagingConstants.RK_AI_INDEX.equals(event.getEventType())) {
            return event.getId().toString();
        }
        try {
            String raw = mapper.readTree(event.getPayload()).path("event_id").asText();
            UUID id = UUID.fromString(raw);
            if (!id.toString().equals(raw)) throw new IllegalArgumentException("Invalid AI event ID");
            return raw;
        } catch (JsonProcessingException | IllegalArgumentException exception) {
            throw new IllegalArgumentException("Invalid AI index outbox payload for event " + event.getId(), exception);
        }
    }
}
