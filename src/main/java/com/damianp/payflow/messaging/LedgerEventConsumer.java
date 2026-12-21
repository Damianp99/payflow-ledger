package com.damianp.payflow.messaging;

import com.damianp.payflow.observability.LedgerMetrics;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.DltHandler;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.annotation.RetryableTopic;
import org.springframework.kafka.retrytopic.DltStrategy;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.retry.annotation.Backoff;
import org.springframework.stereotype.Component;

@Component
public class LedgerEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(LedgerEventConsumer.class);

    private final ObjectMapper objectMapper;
    private final LedgerMetrics metrics;
    private final Set<UUID> processedEventIds = ConcurrentHashMap.newKeySet();
    private final AtomicInteger dltCount = new AtomicInteger();

    public LedgerEventConsumer(ObjectMapper objectMapper, LedgerMetrics metrics) {
        this.objectMapper = objectMapper;
        this.metrics = metrics;
    }

    @RetryableTopic(
            attempts = "3",
            backoff = @Backoff(delay = 250, multiplier = 2.0),
            dltStrategy = DltStrategy.FAIL_ON_ERROR,
            autoCreateTopics = "true"
    )
    @KafkaListener(
            topics = "${payflow.outbox.topic:ledger.events}",
            groupId = "${spring.kafka.consumer.group-id:payflow-ledger-audit}"
    )
    public void onLedgerEvent(String message) {
        LedgerEventPayload payload = parsePayload(message);

        if (!processedEventIds.add(payload.eventId())) {
            log.debug("Skipping duplicate ledger event {}", payload.eventId());
            return;
        }

        if ("POISON_PILL".equalsIgnoreCase(payload.reference())) {
            processedEventIds.remove(payload.eventId());
            throw new IllegalStateException("Rejected poison-pill ledger event: " + payload.eventId());
        }

        log.info("Processed ledger event type={} txId={} amount={} {}",
                payload.eventType(), payload.transactionId(), payload.amount(), payload.currency());
    }

    @DltHandler
    public void onDeadLetter(
            String rawMessage,
            @Header(name = KafkaHeaders.ORIGINAL_TOPIC, required = false) String originalTopic,
            @Header(name = KafkaHeaders.EXCEPTION_MESSAGE, required = false) String errorMessage
    ) {
        dltCount.incrementAndGet();
        metrics.recordDltMessage();
        log.error("Routed message to DLT from topic={} error={} payload={}",
                originalTopic, errorMessage, rawMessage);
    }

    public boolean hasProcessed(UUID eventId) {
        return processedEventIds.contains(eventId);
    }

    public int getProcessedCount() {
        return processedEventIds.size();
    }

    public int getDltCount() {
        return dltCount.get();
    }

    private LedgerEventPayload parsePayload(String message) {
        try {
            return objectMapper.readValue(message, LedgerEventPayload.class);
        } catch (JsonProcessingException ex) {
            throw new IllegalArgumentException("Malformed ledger event JSON", ex);
        }
    }
}
