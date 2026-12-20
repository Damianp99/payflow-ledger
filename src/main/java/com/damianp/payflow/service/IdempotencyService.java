package com.damianp.payflow.service;

import com.damianp.payflow.domain.IdempotencyRecord;
import com.damianp.payflow.exception.IdempotencyConflictException;
import com.damianp.payflow.repository.IdempotencyRecordRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class IdempotencyService {

    private final IdempotencyRecordRepository repository;
    private final ObjectMapper objectMapper;

    public IdempotencyService(IdempotencyRecordRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    public String hashPayload(String canonicalPayload) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(canonicalPayload.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hashed);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm not available", ex);
        }
    }

    public Optional<TransferResult> findReplay(String key, String requestHash) {
        return repository.findByIdempotencyKey(key).map(record -> toReplayResult(record, key, requestHash));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Optional<TransferResult> findReplayInNewTransaction(String key, String requestHash) {
        return repository.findByIdempotencyKey(key).map(record -> toReplayResult(record, key, requestHash));
    }

    public void store(String key, String operation, String requestHash, int status, TransferResult result) {
        IdempotencyRecord record = new IdempotencyRecord(
                UUID.randomUUID(),
                key,
                operation,
                requestHash,
                status,
                serialize(result),
                Instant.now()
        );
        repository.saveAndFlush(record);
    }

    private TransferResult toReplayResult(IdempotencyRecord record, String key, String requestHash) {
        if (!record.getRequestHash().equals(requestHash)) {
            throw new IdempotencyConflictException(key);
        }
        TransferResult stored = deserialize(record.getResponseBody());
        return new TransferResult(
                stored.transactionId(),
                stored.operation(),
                stored.sourceAccountId(),
                stored.targetAccountId(),
                stored.amount(),
                stored.currency(),
                stored.targetBalanceAfter(),
                stored.createdAt(),
                true
        );
    }

    private String serialize(TransferResult result) {
        try {
            return objectMapper.writeValueAsString(result);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize idempotency response", ex);
        }
    }

    private TransferResult deserialize(String json) {
        try {
            return objectMapper.readValue(json, TransferResult.class);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize idempotency response", ex);
        }
    }
}
