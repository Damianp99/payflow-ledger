package com.damianp.payflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.damianp.payflow.domain.Account;
import com.damianp.payflow.domain.OutboxStatus;
import com.damianp.payflow.messaging.OutboxPublisher;
import com.damianp.payflow.repository.OutboxEventRepository;
import com.damianp.payflow.service.AccountService;
import com.damianp.payflow.service.LedgerTransferService;
import com.damianp.payflow.service.TransferResult;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Full Postgres 16 + Apache Kafka container integration test.
 * Automatically skipped on machines without a running Docker daemon.
 */
@SpringBootTest(properties = "payflow.outbox.enabled=false")
@Testcontainers(disabledWithoutDocker = true)
class PostgresKafkaTestcontainersIT {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer(DockerImageName.parse("apache/kafka:3.8.1"));

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @Autowired
    private AccountService accountService;

    @Autowired
    private LedgerTransferService transferService;

    @Autowired
    private OutboxPublisher outboxPublisher;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Test
    void persistsLedgerEntriesAndPublishesOutboxToRealKafka() {
        Account alice = accountService.createAccount("Alice TC", "EUR");
        Account bob = accountService.createAccount("Bob TC", "EUR");

        transferService.topUp("tc-topup-1", alice.getId(), new BigDecimal("150.00"), "seed");
        TransferResult tx = transferService.transfer("tc-tx-1", alice.getId(), bob.getId(), new BigDecimal("40.00"), "rent");

        assertThat(tx.replayed()).isFalse();
        assertThat(accountService.getAccount(alice.getId()).getBalance()).isEqualByComparingTo("110.0000");
        assertThat(accountService.getAccount(bob.getId()).getBalance()).isEqualByComparingTo("40.0000");

        int published = outboxPublisher.publishPendingBatch();
        assertThat(published).isGreaterThanOrEqualTo(2);
        assertThat(outboxEventRepository.countByStatus(OutboxStatus.PENDING)).isZero();
    }
}
