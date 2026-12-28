package com.damianp.payflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.damianp.payflow.domain.OutboxStatus;
import com.damianp.payflow.messaging.LedgerEventConsumer;
import com.damianp.payflow.messaging.OutboxPublisher;
import com.damianp.payflow.repository.OutboxEventRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EmbeddedKafka(partitions = 1, topics = {"ledger.events", "ledger.events-dlt"})
class LedgerIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private OutboxPublisher outboxPublisher;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private LedgerEventConsumer ledgerEventConsumer;

    @Test
    void endToEndTopUpTransferIdempotencyOutboxAndKafkaFlow() throws Exception {
        String aliceId = createAccount("Alice");
        String bobId = createAccount("Bob");

        // 1. Top up Alice with 100.00 EUR
        MvcResult topUp1 = mockMvc.perform(post("/api/v1/transfers/top-up")
                        .header("Idempotency-Key", "topup-alice-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"accountId": "%s", "amount": 100.00, "reference": "initial-funding"}
                                """.formatted(aliceId)))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "false"))
                .andExpect(jsonPath("$.targetBalanceAfter").value(100.0))
                .andReturn();

        String topUpTxId = objectMapper.readTree(topUp1.getResponse().getContentAsString())
                .get("transactionId").asText();

        // 2. Replay same top-up request -> must return same transactionId without crediting twice
        mockMvc.perform(post("/api/v1/transfers/top-up")
                        .header("Idempotency-Key", "topup-alice-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"accountId": "%s", "amount": 100.00, "reference": "initial-funding"}
                                """.formatted(aliceId)))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.transactionId").value(topUpTxId));

        // 3. Reusing same key with a different amount -> 409 Conflict RFC 9457 ProblemDetail
        mockMvc.perform(post("/api/v1/transfers/top-up")
                        .header("Idempotency-Key", "topup-alice-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"accountId": "%s", "amount": 250.00, "reference": "tampered"}
                                """.formatted(aliceId)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("IDEMPOTENCY_CONFLICT"));

        // 4. Transfer 35.50 EUR from Alice to Bob
        mockMvc.perform(post("/api/v1/transfers")
                        .header("Idempotency-Key", "tx-alice-bob-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sourceAccountId": "%s", "targetAccountId": "%s", "amount": 35.50, "reference": "invoice-42"}
                                """.formatted(aliceId, bobId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.targetBalanceAfter").value(35.5));

        // 5. Attempting to transfer more than remaining balance -> 422 Insufficient Funds
        mockMvc.perform(post("/api/v1/transfers")
                        .header("Idempotency-Key", "tx-alice-bob-overdraft")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sourceAccountId": "%s", "targetAccountId": "%s", "amount": 500.00, "reference": "overdraft"}
                                """.formatted(aliceId, bobId)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("INSUFFICIENT_FUNDS"));

        // 6. Verify balances and double-entry ledger records
        mockMvc.perform(get("/api/v1/accounts/" + aliceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balance").value(64.5));

        mockMvc.perform(get("/api/v1/accounts/" + bobId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balance").value(35.5));

        mockMvc.perform(get("/api/v1/accounts/" + aliceId + "/entries"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));

        // 7. Publish pending outbox events to EmbeddedKafka and verify consumer receives them
        int processedBefore = ledgerEventConsumer.getProcessedCount();
        int published = outboxPublisher.publishPendingBatch();
        assertThat(published).isGreaterThanOrEqualTo(2);
        assertThat(outboxEventRepository.countByStatus(OutboxStatus.PENDING)).isZero();

        Awaitility.await()
                .atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(ledgerEventConsumer.getProcessedCount())
                        .isGreaterThanOrEqualTo(processedBefore + 2));
    }

    @Test
    void routesPoisonPillEventToDeadLetterTopic() throws Exception {
        String accountId = createAccount("DltUser");
        int dltBefore = ledgerEventConsumer.getDltCount();

        mockMvc.perform(post("/api/v1/transfers/top-up")
                        .header("Idempotency-Key", "poison-pill-key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"accountId": "%s", "amount": 10.00, "reference": "POISON_PILL"}
                                """.formatted(accountId)))
                .andExpect(status().isOk());

        outboxPublisher.publishPendingBatch();

        Awaitility.await()
                .atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> assertThat(ledgerEventConsumer.getDltCount())
                        .isGreaterThan(dltBefore));
    }

    @Test
    void exposesOpenApiSpecificationWithLedgerEndpoints() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.info.title").value("Payflow Ledger API"))
                .andExpect(jsonPath("$.paths['/api/v1/accounts']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/transfers']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/transfers/top-up']").exists());
    }

    private String createAccount(String ownerName) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/accounts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"ownerName": "%s", "currency": "EUR"}
                                """.formatted(ownerName)))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        return json.get("id").asText();
    }
}
