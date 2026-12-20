package com.damianp.payflow.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record TransferResult(
        UUID transactionId,
        String operation,
        UUID sourceAccountId,
        UUID targetAccountId,
        BigDecimal amount,
        String currency,
        BigDecimal targetBalanceAfter,
        Instant createdAt,
        boolean replayed
) {
}
