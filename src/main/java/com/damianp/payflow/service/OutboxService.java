package com.damianp.payflow.service;

import com.damianp.payflow.domain.OutboxEvent;
import com.damianp.payflow.messaging.LedgerEventPayload;
import com.damianp.payflow.repository.OutboxEventRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class OutboxService {

    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;

    public OutboxService(OutboxEventRepository outboxEventRepository, ObjectMapper objectMapper) {
        this.outboxEventRepository = outboxEventRepository;
        this.objectMapper = objectMapper;
    }

    public OutboxEvent enqueue(String aggregateType, UUID aggregateId, LedgerEventPayload payload) {
        String serialized;
        try {
            serialized = objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize outbox payload", ex);
        }

        OutboxEvent event = new OutboxEvent(
                payload.eventId(),
                aggregateType,
                aggregateId,
                payload.eventType(),
                serialized,
                Instant.now()
        );
        return outboxEventRepository.save(event);
    }
}
