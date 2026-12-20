package com.damianp.payflow.api.dto;

import com.damianp.payflow.domain.LedgerEntry;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record LedgerEntryResponse(
        UUID id,
        UUID transactionId,
        String entryType,
        BigDecimal amount,
        String currency,
        BigDecimal balanceAfter,
        String reference,
        Instant createdAt
) {
    public static LedgerEntryResponse from(LedgerEntry entry) {
        return new LedgerEntryResponse(
                entry.getId(),
                entry.getTransactionId(),
                entry.getEntryType().name(),
                entry.getAmount(),
                entry.getCurrency(),
                entry.getBalanceAfter(),
                entry.getReference(),
                entry.getCreatedAt()
        );
    }
}
