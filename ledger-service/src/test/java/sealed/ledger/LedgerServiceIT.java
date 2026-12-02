package sealed.ledger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import sealed.ledger.chain.HashChain;
import sealed.ledger.chain.VerificationResult;
import sealed.ledger.domain.LedgerEntryRepository;
import sealed.ledger.messaging.LedgerAmqpConfig;
import sealed.ledger.web.LedgerEntryResponse;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * ledger-service against a real PostgreSQL and a real RabbitMQ (Testcontainers): events published on
 * sealed.events are appended in order, a redelivered event id is skipped, an invalid message is
 * discarded, and an edit made directly in the database is detected at exactly the edited index.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class LedgerServiceIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    @ServiceConnection
    static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:3.13-management-alpine");

    @Autowired
    RabbitTemplate rabbitTemplate;

    @Autowired
    TestRestTemplate rest;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    LedgerEntryRepository repository;

    @BeforeEach
    void emptyLedger() {
        repository.deleteAll();
    }

    /** Same JSON shape as the orchestrator and evidence-service events (frozen at the kickoff). */
    private static String event(UUID eventId, String type, UUID evidenceId, String payloadJson) {
        return "{\"eventId\":\"" + eventId + "\",\"type\":\"" + type + "\",\"evidenceId\":\"" + evidenceId
                + "\",\"occurredAt\":\"" + Instant.now() + "\",\"payload\":" + payloadJson + "}";
    }

    private void publish(String routingKey, String body) {
        Message message = MessageBuilder.withBody(body.getBytes(StandardCharsets.UTF_8))
                .setContentType("application/json")
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                .build();
        rabbitTemplate.send(LedgerAmqpConfig.EXCHANGE, routingKey, message);
    }

    private void awaitEntries(long count) {
        await().atMost(Duration.ofSeconds(20)).until(() -> repository.count() == count);
    }

    private VerificationResult verify() {
        ResponseEntity<VerificationResult> response = rest.getForEntity("/api/v1/ledger/verify", VerificationResult.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return response.getBody();
    }

    @Test
    void eventsAreChainedDeduplicatedAndTamperingIsDetected() {
        UUID evidence = UUID.randomUUID();
        UUID admission = UUID.randomUUID();
        publish("admission.completed", event(admission, "admission.completed", evidence,
                "{\"orderId\":\"ORD-1\",\"sha256\":\"" + "a".repeat(64) + "\",\"holder\":\"inv-001\"}"));
        publish("custody.transferred", event(UUID.randomUUID(), "custody.transferred", evidence,
                "{\"from\":\"inv-001\",\"to\":\"inv-002\"}"));
        awaitEntries(2);

        // a redelivery of the same event id and an invalid message change nothing...
        publish("admission.completed", event(admission, "admission.completed", evidence, "{}"));
        publish("custody.transferred", "this is not an event");
        // ...and the next valid event (consumed after them, single consumer) still lands at index 2
        publish("custody.transferred", event(UUID.randomUUID(), "custody.transferred", evidence,
                "{\"from\":\"inv-002\",\"to\":\"inv-003\"}"));
        awaitEntries(3);

        LedgerEntryResponse[] entries = rest.getForObject("/api/v1/ledger/entries?evidenceId=" + evidence,
                LedgerEntryResponse[].class);
        assertThat(entries).extracting(LedgerEntryResponse::index).containsExactly(0L, 1L, 2L);
        assertThat(entries).extracting(LedgerEntryResponse::eventType)
                .containsExactly("admission.completed", "custody.transferred", "custody.transferred");
        assertThat(entries[0].eventId()).isEqualTo(admission);
        assertThat(entries[0].previousHash()).isEqualTo(HashChain.GENESIS_PREVIOUS_HASH);
        assertThat(entries[1].previousHash()).isEqualTo(entries[0].hash());
        assertThat(entries[2].previousHash()).isEqualTo(entries[1].hash());
        assertThat(entries[1].payload()).contains("\"to\":\"inv-002\"");

        VerificationResult intact = verify();
        assertThat(intact.valid()).isTrue();
        assertThat(intact.entries()).isEqualTo(3);
        assertThat(intact.lastHash()).isEqualTo(entries[2].hash());

        // what tamper-demo.sh does: edit one old entry directly in ledger-db
        jdbc.update("UPDATE ledger_entries SET payload = replace(payload, 'inv-002', 'inv-666') WHERE entry_index = 1");

        VerificationResult tampered = verify();
        assertThat(tampered.valid()).isFalse();
        assertThat(tampered.firstBrokenIndex()).isEqualTo(1L);
    }

    @Test
    void unknownEntryIsA404ProblemDetail() {
        ResponseEntity<String> response = rest.getForEntity("/api/v1/ledger/entries/999", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody()).contains("no ledger entry with index 999");
    }
}
