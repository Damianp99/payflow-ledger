package com.damianp.payflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.damianp.payflow.domain.Account;
import com.damianp.payflow.domain.EntryType;
import com.damianp.payflow.domain.FundingAccounts;
import com.damianp.payflow.domain.LedgerEntry;
import com.damianp.payflow.repository.AccountRepository;
import com.damianp.payflow.repository.LedgerEntryRepository;
import com.damianp.payflow.service.AccountService;
import com.damianp.payflow.service.LedgerTransferService;
import com.damianp.payflow.exception.ConcurrentTransferException;
import com.damianp.payflow.service.TransferResult;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EmbeddedKafka(partitions = 1, topics = {"ledger.events", "ledger.events-dlt"})
class TopUpDoubleEntryTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AccountService accountService;

    @Autowired
    private LedgerTransferService transferService;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private LedgerEntryRepository ledgerEntryRepository;

    @Test
    void topUpWritesBalancedDebitAndCredit() {
        Account alice = accountService.createAccount("Alice DE", "EUR");

        TransferResult result = transferService.topUp(key(), alice.getId(), new BigDecimal("100.00"), "funding");

        List<LedgerEntry> entries = ledgerEntryRepository.findByTransactionId(result.transactionId());
        assertThat(entries).hasSize(2);

        LedgerEntry debit = entries.stream().filter(e -> e.getEntryType() == EntryType.DEBIT).findFirst().orElseThrow();
        LedgerEntry credit = entries.stream().filter(e -> e.getEntryType() == EntryType.CREDIT).findFirst().orElseThrow();

        assertThat(debit.getAccountId()).isEqualTo(FundingAccounts.EXTERNAL_FUNDING_ID);
        assertThat(credit.getAccountId()).isEqualTo(alice.getId());
        assertThat(debit.getAmount()).isEqualByComparingTo(credit.getAmount());
        assertThat(signedSum(entries)).isEqualByComparingTo(BigDecimal.ZERO);

        assertThat(accountService.getAccount(alice.getId()).getBalance()).isEqualByComparingTo("100.0000");
        assertThat(debit.getBalanceAfter()).isEqualByComparingTo(fundingBalance());
    }

    @Test
    void replayingTopUpDoesNotPostSecondDebit() {
        Account alice = accountService.createAccount("Alice Replay", "EUR");
        String idempotencyKey = key();
        BigDecimal fundingBefore = fundingBalance();

        TransferResult first = transferService.topUp(idempotencyKey, alice.getId(), new BigDecimal("40.00"), "once");
        TransferResult replay = transferService.topUp(idempotencyKey, alice.getId(), new BigDecimal("40.00"), "once");

        assertThat(replay.replayed()).isTrue();
        assertThat(replay.transactionId()).isEqualTo(first.transactionId());
        assertThat(ledgerEntryRepository.findByTransactionId(first.transactionId())).hasSize(2);
        assertThat(accountService.getAccount(alice.getId()).getBalance()).isEqualByComparingTo("40.0000");
        assertThat(fundingBalance()).isEqualByComparingTo(fundingBefore.subtract(new BigDecimal("40.00")));
    }

    @Test
    void balancesOfAllAccountsSumToZeroAfterTopUpsAndTransfers() {
        Account alice = accountService.createAccount("Alice Sum", "EUR");
        Account bob = accountService.createAccount("Bob Sum", "EUR");

        transferService.topUp(key(), alice.getId(), new BigDecimal("100.00"), "funding");
        transferService.topUp(key(), bob.getId(), new BigDecimal("25.50"), "funding");
        transferService.transfer(key(), alice.getId(), bob.getId(), new BigDecimal("35.50"), "invoice");

        assertThat(accountService.getAccount(alice.getId()).getBalance()).isEqualByComparingTo("64.5000");
        assertThat(accountService.getAccount(bob.getId()).getBalance()).isEqualByComparingTo("61.0000");

        BigDecimal total = accountRepository.findAll().stream()
                .map(Account::getBalance)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(total).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(signedSum(ledgerEntryRepository.findAll())).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    void concurrentTopUpsKeepBalancesConsistent() throws Exception {
        Account alice = accountService.createAccount("Alice Concurrent", "EUR");
        BigDecimal fundingBefore = fundingBalance();
        int threads = 6;

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Callable<TransferResult>> tasks = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                String idempotencyKey = key();
                // Same idempotency key on retry, as a client would do after a 409 concurrency conflict.
                tasks.add(() -> topUpWithClientRetry(idempotencyKey, alice.getId(), new BigDecimal("10.00")));
            }
            for (Future<TransferResult> future : pool.invokeAll(tasks)) {
                future.get();
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(accountService.getAccount(alice.getId()).getBalance()).isEqualByComparingTo("60.0000");
        assertThat(fundingBalance()).isEqualByComparingTo(fundingBefore.subtract(new BigDecimal("60.00")));
    }

    @Test
    void fundingAccountIsHiddenFromTheApi() throws Exception {
        Account alice = accountService.createAccount("Alice Hidden", "EUR");
        Account bob = accountService.createAccount("Bob Hidden", "EUR");
        transferService.topUp(key(), alice.getId(), new BigDecimal("50.00"), "funding");
        String funding = FundingAccounts.EXTERNAL_FUNDING_ID.toString();

        mockMvc.perform(get("/api/v1/accounts/" + funding))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/accounts/" + funding + "/entries"))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/v1/transfers/top-up")
                        .header("Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"accountId": "%s", "amount": 10.00}
                                """.formatted(funding)))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/v1/transfers")
                        .header("Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sourceAccountId": "%s", "targetAccountId": "%s", "amount": 10.00}
                                """.formatted(funding, bob.getId())))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/v1/transfers")
                        .header("Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sourceAccountId": "%s", "targetAccountId": "%s", "amount": 10.00}
                                """.formatted(alice.getId(), funding)))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/v1/accounts/" + alice.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balance").value(50.0));
        mockMvc.perform(get("/api/v1/accounts/" + bob.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balance").value(0.0));
    }

    private TransferResult topUpWithClientRetry(String idempotencyKey, UUID accountId, BigDecimal amount) {
        for (int attempt = 1; ; attempt++) {
            try {
                return transferService.topUp(idempotencyKey, accountId, amount, "parallel");
            } catch (ConcurrentTransferException ex) {
                if (attempt >= 20) {
                    throw ex;
                }
            }
        }
    }

    private BigDecimal fundingBalance() {
        return accountRepository.findById(FundingAccounts.EXTERNAL_FUNDING_ID).orElseThrow().getBalance();
    }

    private static BigDecimal signedSum(List<LedgerEntry> entries) {
        return entries.stream()
                .map(e -> e.getEntryType() == EntryType.CREDIT ? e.getAmount() : e.getAmount().negate())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static String key() {
        return "test-" + UUID.randomUUID();
    }
}
