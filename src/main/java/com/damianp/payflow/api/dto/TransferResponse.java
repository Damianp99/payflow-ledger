package com.damianp.payflow.api.dto;

import com.damianp.payflow.service.TransferResult;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record TransferResponse(
        UUID transactionId,
        String operation,
        UUID sourceAccountId,
        UUID targetAccountId,
        BigDecimal amount,
        String currency,
        BigDecimal targetBalanceAfter,
        Instant createdAt
) {
    public static TransferResponse from(TransferResult result) {
        return new TransferResponse(
                result.transactionId(),
                result.operation(),
                result.sourceAccountId(),
                result.targetAccountId(),
                result.amount(),
                result.currency(),
                result.targetBalanceAfter(),
                result.createdAt()
        );
    }
}
