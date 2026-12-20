package com.damianp.payflow.messaging;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record LedgerEventPayload(
        UUID eventId,
        UUID transactionId,
        String eventType,
        UUID sourceAccountId,
        UUID targetAccountId,
        BigDecimal amount,
        String currency,
        String reference,
        Instant occurredAt
) {
}
