package com.damianp.payflow.service;

import com.damianp.payflow.domain.Account;
import com.damianp.payflow.domain.LedgerEntry;
import com.damianp.payflow.exception.AccountNotFoundException;
import com.damianp.payflow.exception.InvalidTransferException;
import com.damianp.payflow.repository.AccountRepository;
import com.damianp.payflow.repository.LedgerEntryRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountService {

    private final AccountRepository accountRepository;
    private final LedgerEntryRepository ledgerEntryRepository;
    private final String defaultCurrency;

    public AccountService(
            AccountRepository accountRepository,
            LedgerEntryRepository ledgerEntryRepository,
            @Value("${payflow.ledger.default-currency:EUR}") String defaultCurrency
    ) {
        this.accountRepository = accountRepository;
        this.ledgerEntryRepository = ledgerEntryRepository;
        this.defaultCurrency = defaultCurrency.toUpperCase(Locale.ROOT);
    }

    @Transactional
    public Account createAccount(String ownerName, String currency) {
        String resolvedCurrency = (currency == null || currency.isBlank())
                ? defaultCurrency
                : currency.trim().toUpperCase(Locale.ROOT);

        if (!defaultCurrency.equals(resolvedCurrency)) {
            throw new InvalidTransferException("Only " + defaultCurrency + " accounts are supported in this PoC");
        }

        Account account = new Account(
                UUID.randomUUID(),
                ownerName.trim(),
                resolvedCurrency,
                BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP),
                Instant.now()
        );
        return accountRepository.save(account);
    }

    @Transactional(readOnly = true)
    public Account getAccount(UUID accountId) {
        return accountRepository.findById(accountId)
                .filter(account -> !account.isSystemAccount())
                .orElseThrow(() -> new AccountNotFoundException(accountId));
    }

    @Transactional(readOnly = true)
    public List<LedgerEntry> getEntries(UUID accountId, int limit) {
        // System accounts (external funding) are internal and reported as not found.
        getAccount(accountId);
        int safeLimit = Math.max(1, Math.min(limit, 100));
        return ledgerEntryRepository.findByAccountIdOrderByCreatedAtDesc(accountId, PageRequest.of(0, safeLimit));
    }
}
