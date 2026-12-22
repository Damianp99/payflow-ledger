package com.damianp.payflow.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.damianp.payflow.domain.IdempotencyRecord;
import com.damianp.payflow.exception.IdempotencyConflictException;
import com.damianp.payflow.repository.IdempotencyRecordRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class IdempotencyServiceTest {

    private IdempotencyRecordRepository repository;
    private ObjectMapper objectMapper;
    private IdempotencyService service;

    @BeforeEach
    void setUp() {
        repository = mock(IdempotencyRecordRepository.class);
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        service = new IdempotencyService(repository, objectMapper);
    }

    @Test
    void replaysStoredResultWhenRequestHashMatches() throws Exception {
        UUID txId = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();
        TransferResult original = new TransferResult(
                txId, "TOP_UP", null, targetId, new BigDecimal("50.0000"), "EUR",
                new BigDecimal("50.0000"), Instant.now(), false
        );
        String hash = service.hashPayload("TOP_UP|" + targetId + "|50.0000");

        when(repository.findByIdempotencyKey("key-1")).thenReturn(Optional.of(new IdempotencyRecord(
                UUID.randomUUID(), "key-1", "TOP_UP", hash, 200,
                objectMapper.writeValueAsString(original), Instant.now()
        )));

        Optional<TransferResult> replayed = service.findReplay("key-1", hash);

        assertThat(replayed).isPresent();
        assertThat(replayed.get().transactionId()).isEqualTo(txId);
        assertThat(replayed.get().replayed()).isTrue();
    }

    @Test
    void throwsConflictWhenKeyReusedWithDifferentPayloadHash() {
        when(repository.findByIdempotencyKey("key-1")).thenReturn(Optional.of(new IdempotencyRecord(
                UUID.randomUUID(), "key-1", "TOP_UP", "stored-hash", 200, "{}", Instant.now()
        )));

        assertThatThrownBy(() -> service.findReplay("key-1", "different-hash"))
                .isInstanceOf(IdempotencyConflictException.class);
    }
}
