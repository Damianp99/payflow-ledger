package com.damianp.payflow.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public final class LedgerEntryFactory {

    private LedgerEntryFactory() {
    }

    public static LedgerEntry credit(UUID txId, Account account, BigDecimal amount, String reference, Instant now) {
        return new LedgerEntry(
                UUID.randomUUID(),
                txId,
                account.getId(),
                EntryType.CREDIT,
                amount,
                account.getCurrency(),
                account.getBalance(),
                reference,
                now
        );
    }

    public static LedgerEntry debit(UUID txId, Account account, BigDecimal amount, String reference, Instant now) {
        return new LedgerEntry(
                UUID.randomUUID(),
                txId,
                account.getId(),
                EntryType.DEBIT,
                amount,
                account.getCurrency(),
                account.getBalance(),
                reference,
                now
        );
    }
}
