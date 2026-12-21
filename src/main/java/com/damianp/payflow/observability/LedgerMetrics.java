package com.damianp.payflow.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

@Component
public class LedgerMetrics {

    private final MeterRegistry meterRegistry;

    public LedgerMetrics(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
    }

    public void recordOperation(String operation, String outcome, long durationNanos) {
        Counter.builder("payflow.ledger.operations")
                .tag("operation", operation)
                .tag("outcome", outcome)
                .register(meterRegistry)
                .increment();

        Timer.builder("payflow.ledger.operation.duration")
                .tag("operation", operation)
                .tag("outcome", outcome)
                .register(meterRegistry)
                .record(durationNanos, TimeUnit.NANOSECONDS);
    }

    public void recordIdempotentReplay(String operation) {
        Counter.builder("payflow.idempotency.replays")
                .tag("operation", operation)
                .register(meterRegistry)
                .increment();
    }

    public void recordOutboxPublished(int count) {
        if (count > 0) {
            Counter.builder("payflow.outbox.published")
                    .register(meterRegistry)
                    .increment(count);
        }
    }

    public void recordDltMessage() {
        Counter.builder("payflow.kafka.dlt.messages")
                .register(meterRegistry)
                .increment();
    }
}
