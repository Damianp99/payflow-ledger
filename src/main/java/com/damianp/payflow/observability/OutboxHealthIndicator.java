package com.damianp.payflow.observability;

import com.damianp.payflow.domain.OutboxStatus;
import com.damianp.payflow.repository.OutboxEventRepository;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.stereotype.Component;

@Component
public class OutboxHealthIndicator implements HealthIndicator {

    private static final long PENDING_WARN_THRESHOLD = 500L;

    private final OutboxEventRepository outboxEventRepository;

    public OutboxHealthIndicator(OutboxEventRepository outboxEventRepository) {
        this.outboxEventRepository = outboxEventRepository;
    }

    @Override
    public Health health() {
        long pending = outboxEventRepository.countByStatus(OutboxStatus.PENDING);
        long failed = outboxEventRepository.countByStatus(OutboxStatus.FAILED);

        Health.Builder builder = (failed > 0 || pending > PENDING_WARN_THRESHOLD)
                ? Health.down()
                : Health.up();

        return builder
                .withDetail("pendingEvents", pending)
                .withDetail("failedEvents", failed)
                .build();
    }
}
