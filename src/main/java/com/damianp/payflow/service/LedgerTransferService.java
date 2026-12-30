package com.damianp.payflow.service;

import com.damianp.payflow.domain.Account;
import com.damianp.payflow.domain.AccountStatus;
import com.damianp.payflow.domain.FundingAccounts;
import com.damianp.payflow.domain.LedgerEntry;
import com.damianp.payflow.domain.LedgerEntryFactory;
import com.damianp.payflow.domain.MoneyPolicy;
import com.damianp.payflow.exception.AccountNotFoundException;
import com.damianp.payflow.exception.ConcurrentTransferException;
import com.damianp.payflow.exception.InsufficientFundsException;
import com.damianp.payflow.exception.InvalidTransferException;
import com.damianp.payflow.messaging.LedgerEventPayload;
import com.damianp.payflow.observability.LedgerMetrics;
import com.damianp.payflow.repository.AccountRepository;
import com.damianp.payflow.repository.LedgerEntryRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class LedgerTransferService {

    private final AccountRepository accountRepository;
    private final LedgerEntryRepository ledgerEntryRepository;
    private final IdempotencyService idempotencyService;
    private final OutboxService outboxService;
    private final LedgerMetrics metrics;
    private final TransactionTemplate transactionTemplate;
    private final int maxOptimisticRetries;

    public LedgerTransferService(
            AccountRepository accountRepository,
            LedgerEntryRepository ledgerEntryRepository,
            IdempotencyService idempotencyService,
            OutboxService outboxService,
            LedgerMetrics metrics,
            PlatformTransactionManager transactionManager,
            @Value("${payflow.ledger.max-optimistic-retries:3}") int maxOptimisticRetries
    ) {
        this.accountRepository = accountRepository;
        this.ledgerEntryRepository = ledgerEntryRepository;
        this.idempotencyService = idempotencyService;
        this.outboxService = outboxService;
        this.metrics = metrics;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.transactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.maxOptimisticRetries = Math.max(1, maxOptimisticRetries);
    }

    public TransferResult topUp(String idempotencyKey, UUID accountId, BigDecimal rawAmount, String reference) {
        long startNanos = System.nanoTime();
        try {
            BigDecimal amount = MoneyPolicy.normalizePositiveAmount(rawAmount);
            String key = validateIdempotencyKey(idempotencyKey);
            String requestHash = idempotencyService.hashPayload("TOP_UP|" + accountId + "|" + amount.toPlainString());

            TransferResult result = executeIdempotentWithRetry(key, requestHash, () -> transactionTemplate.execute(status -> {
                Optional<TransferResult> replay = idempotencyService.findReplay(key, requestHash);
                if (replay.isPresent()) {
                    return replay.get();
                }

                Account account = loadCustomerAccount(accountId);

                // Double entry: the funding account is debited and the customer account is credited.
                Account funding = accountRepository.findById(FundingAccounts.EXTERNAL_FUNDING_ID)
                        .filter(Account::isSystemAccount)
                        .orElseThrow(() -> new IllegalStateException("External funding account is missing"));
                ensureActive(account);
                ensureActive(funding);
                MoneyPolicy.ensureSameCurrency(funding, account);

                Instant now = Instant.now();
                UUID txId = UUID.randomUUID();
                String resolvedReference = reference != null ? reference : "top-up";

                funding.debit(amount, now);
                account.credit(amount, now);
                saveInIdOrder(funding, account);

                ledgerEntryRepository.save(LedgerEntryFactory.debit(txId, funding, amount, resolvedReference, now));
                LedgerEntry creditEntry = LedgerEntryFactory.credit(txId, account, amount, resolvedReference, now);
                ledgerEntryRepository.save(creditEntry);

                outboxService.enqueue("ACCOUNT", account.getId(), new LedgerEventPayload(
                        UUID.randomUUID(),
                        txId,
                        "TOP_UP_COMPLETED",
                        null,
                        account.getId(),
                        amount,
                        account.getCurrency(),
                        resolvedReference,
                        now
                ));

                TransferResult created = new TransferResult(
                        txId,
                        "TOP_UP",
                        null,
                        account.getId(),
                        amount,
                        account.getCurrency(),
                        account.getBalance(),
                        now,
                        false
                );
                idempotencyService.store(key, "TOP_UP", requestHash, 200, created);
                return created;
            }));

            if (result.replayed()) {
                metrics.recordIdempotentReplay("TOP_UP");
            }
            metrics.recordOperation("TOP_UP", "success", System.nanoTime() - startNanos);
            return result;
        } catch (RuntimeException ex) {
            metrics.recordOperation("TOP_UP", "error", System.nanoTime() - startNanos);
            throw ex;
        }
    }

    public TransferResult transfer(
            String idempotencyKey,
            UUID sourceAccountId,
            UUID targetAccountId,
            BigDecimal rawAmount,
            String reference
    ) {
        long startNanos = System.nanoTime();
        try {
            BigDecimal amount = MoneyPolicy.normalizePositiveAmount(rawAmount);
            String key = validateIdempotencyKey(idempotencyKey);
            if (sourceAccountId.equals(targetAccountId)) {
                throw new InvalidTransferException("Source and target accounts must be different");
            }

            String requestHash = idempotencyService.hashPayload(
                    "TRANSFER|" + sourceAccountId + "|" + targetAccountId + "|" + amount.toPlainString()
            );

            TransferResult result = executeIdempotentWithRetry(key, requestHash, () -> transactionTemplate.execute(status -> {
                Optional<TransferResult> replay = idempotencyService.findReplay(key, requestHash);
                if (replay.isPresent()) {
                    return replay.get();
                }

                Account source = loadCustomerAccount(sourceAccountId);
                Account target = loadCustomerAccount(targetAccountId);

                ensureActive(source);
                ensureActive(target);
                MoneyPolicy.ensureSameCurrency(source, target);

                if (source.getBalance().compareTo(amount) < 0) {
                    throw new InsufficientFundsException(source.getId(), source.getBalance(), amount);
                }

                Instant now = Instant.now();
                UUID txId = UUID.randomUUID();

                source.debit(amount, now);
                target.credit(amount, now);
                saveInIdOrder(source, target);

                ledgerEntryRepository.save(LedgerEntryFactory.debit(txId, source, amount, reference, now));
                ledgerEntryRepository.save(LedgerEntryFactory.credit(txId, target, amount, reference, now));

                outboxService.enqueue("TRANSFER", txId, new LedgerEventPayload(
                        UUID.randomUUID(),
                        txId,
                        "TRANSFER_COMPLETED",
                        source.getId(),
                        target.getId(),
                        amount,
                        source.getCurrency(),
                        reference,
                        now
                ));

                TransferResult created = new TransferResult(
                        txId,
                        "TRANSFER",
                        source.getId(),
                        target.getId(),
                        amount,
                        source.getCurrency(),
                        target.getBalance(),
                        now,
                        false
                );
                idempotencyService.store(key, "TRANSFER", requestHash, 200, created);
                return created;
            }));

            if (result.replayed()) {
                metrics.recordIdempotentReplay("TRANSFER");
            }
            metrics.recordOperation("TRANSFER", "success", System.nanoTime() - startNanos);
            return result;
        } catch (RuntimeException ex) {
            metrics.recordOperation("TRANSFER", "error", System.nanoTime() - startNanos);
            throw ex;
        }
    }

    private TransferResult executeIdempotentWithRetry(String key, String requestHash, Supplier<TransferResult> action) {
        ObjectOptimisticLockingFailureException lastFailure = null;
        for (int attempt = 1; attempt <= maxOptimisticRetries; attempt++) {
            try {
                return action.get();
            } catch (ObjectOptimisticLockingFailureException ex) {
                lastFailure = ex;
            } catch (DataIntegrityViolationException ex) {
                Optional<TransferResult> replay = idempotencyService.findReplayInNewTransaction(key, requestHash);
                if (replay.isPresent()) {
                    return replay.get();
                }
                throw ex;
            }
        }
        throw new ConcurrentTransferException(
                "Account was updated concurrently; retry limit (" + maxOptimisticRetries + ") exceeded",
                lastFailure
        );
    }

    private String validateIdempotencyKey(String key) {
        if (key == null || key.isBlank()) {
            throw new InvalidTransferException("Idempotency-Key header is required");
        }
        String trimmed = key.trim();
        if (trimmed.length() > 128) {
            throw new InvalidTransferException("Idempotency-Key exceeds maximum length of 128 characters");
        }
        return trimmed;
    }

    private Account loadCustomerAccount(UUID accountId) {
        return accountRepository.findById(accountId)
                .filter(account -> !account.isSystemAccount())
                .orElseThrow(() -> new AccountNotFoundException(accountId));
    }

    /** Flushes both accounts in ascending id order so concurrent writers lock rows in the same order. */
    private void saveInIdOrder(Account first, Account second) {
        if (compareIds(first.getId(), second.getId()) <= 0) {
            accountRepository.saveAndFlush(first);
            accountRepository.saveAndFlush(second);
        } else {
            accountRepository.saveAndFlush(second);
            accountRepository.saveAndFlush(first);
        }
    }

    private static int compareIds(UUID left, UUID right) {
        int cmp = Long.compareUnsigned(left.getMostSignificantBits(), right.getMostSignificantBits());
        return cmp != 0 ? cmp : Long.compareUnsigned(left.getLeastSignificantBits(), right.getLeastSignificantBits());
    }

    private void ensureActive(Account account) {
        if (account.getStatus() != AccountStatus.ACTIVE) {
            throw new InvalidTransferException("Account " + account.getId() + " is not active");
        }
    }
}
