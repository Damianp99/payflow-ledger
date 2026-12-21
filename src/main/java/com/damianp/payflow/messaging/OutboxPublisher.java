package com.damianp.payflow.messaging;

import com.damianp.payflow.domain.OutboxEvent;
import com.damianp.payflow.domain.OutboxStatus;
import com.damianp.payflow.observability.LedgerMetrics;
import com.damianp.payflow.repository.OutboxEventRepository;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    private static final int MAX_PUBLISH_ATTEMPTS = 5;

    private final OutboxEventRepository outboxEventRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final LedgerMetrics metrics;
    private final boolean enabled;
    private final int batchSize;
    private final String topic;

    public OutboxPublisher(
            OutboxEventRepository outboxEventRepository,
            KafkaTemplate<String, String> kafkaTemplate,
            LedgerMetrics metrics,
            @Value("${payflow.outbox.enabled:true}") boolean enabled,
            @Value("${payflow.outbox.batch-size:50}") int batchSize,
            @Value("${payflow.outbox.topic:ledger.events}") String topic
    ) {
        this.outboxEventRepository = outboxEventRepository;
        this.kafkaTemplate = kafkaTemplate;
        this.metrics = metrics;
        this.enabled = enabled;
        this.batchSize = Math.max(1, batchSize);
        this.topic = topic;
    }

    @Scheduled(fixedDelayString = "${payflow.outbox.poll-interval-ms:1000}")
    public void scheduledPublish() {
        if (!enabled) {
            return;
        }
        publishPendingBatch();
    }

    @Transactional
    public int publishPendingBatch() {
        List<OutboxEvent> pending = outboxEventRepository.findByStatusOrderByCreatedAtAsc(
                OutboxStatus.PENDING,
                PageRequest.of(0, batchSize)
        );
        if (pending.isEmpty()) {
            return 0;
        }

        int publishedCount = 0;
        for (OutboxEvent event : pending) {
            try {
                kafkaTemplate.send(topic, event.getAggregateId().toString(), event.getPayload())
                        .get(5, TimeUnit.SECONDS);
                event.markPublished(Instant.now());
                publishedCount++;
            } catch (Exception ex) {
                log.warn("Failed to publish outbox event {} (attempt {}): {}",
                        event.getId(), event.getAttempts() + 1, ex.getMessage());
                event.recordFailure(ex.getMessage(), MAX_PUBLISH_ATTEMPTS);
                if (ex instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            outboxEventRepository.save(event);
        }
        metrics.recordOutboxPublished(publishedCount);
        return publishedCount;
    }
}
