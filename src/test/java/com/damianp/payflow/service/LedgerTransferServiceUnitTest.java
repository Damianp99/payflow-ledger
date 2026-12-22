package com.damianp.payflow.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.damianp.payflow.exception.InvalidTransferException;
import com.damianp.payflow.observability.LedgerMetrics;
import com.damianp.payflow.repository.AccountRepository;
import com.damianp.payflow.repository.LedgerEntryRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

class LedgerTransferServiceUnitTest {

    private LedgerTransferService service;

    @BeforeEach
    void setUp() {
        service = new LedgerTransferService(
                mock(AccountRepository.class),
                mock(LedgerEntryRepository.class),
                mock(IdempotencyService.class),
                mock(OutboxService.class),
                new LedgerMetrics(new SimpleMeterRegistry()),
                mock(PlatformTransactionManager.class),
                3
        );
    }

    @Test
    void rejectsSelfTransfer() {
        UUID accountId = UUID.randomUUID();
        assertThatThrownBy(() -> service.transfer("idem-self", accountId, accountId, new BigDecimal("10.00"), "self"))
                .isInstanceOf(InvalidTransferException.class)
                .hasMessageContaining("must be different");
    }

    @Test
    void rejectsBlankIdempotencyKey() {
        assertThatThrownBy(() -> service.topUp("   ", UUID.randomUUID(), new BigDecimal("10.00"), "ref"))
                .isInstanceOf(InvalidTransferException.class)
                .hasMessageContaining("Idempotency-Key");
    }
}
