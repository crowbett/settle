package io.github.crowbett.settle.transfer;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.crowbett.settle.IntegrationTest;
import io.github.crowbett.settle.TopicProbe;
import io.github.crowbett.settle.account.AccountKind;
import io.github.crowbett.settle.account.AccountService;
import java.time.Duration;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** {@link TransferCompleted} leaves through the transactional outbox: after commit, and never for a rollback. */
@IntegrationTest
class TransferEventsTest {

    private static final String CLIENT = "events-test";
    private static final Duration DELIVERY = Duration.ofSeconds(30);

    @Autowired
    AccountService accounts;

    @Autowired
    TransferService transfers;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    KafkaContainer kafka;

    UUID treasury;
    UUID alice;

    @BeforeEach
    void openAccounts() {
        treasury = accounts.open(CLIENT, "treasury", "USD", AccountKind.SYSTEM).id();
        alice = accounts.open(CLIENT, "alice", "USD", AccountKind.CUSTOMER).id();
    }

    @Test
    void theEventIsSentOnlyAfterTheTransferCommits() {
        try (TopicProbe probe = probe()) {
            UUID id = requireNonNull(tx.execute(status -> {
                UUID transferId = pay(25);
                assertThat(probe.awaitKey(transferId.toString(), Duration.ofSeconds(2)))
                        .as("published before commit")
                        .isEmpty();
                return transferId;
            }));

            ConsumerRecord<String, String> record =
                    probe.awaitKey(id.toString(), DELIVERY).orElseThrow();
            JsonNode event = json.readTree(record.value());
            assertThat(event.get("transferId").asString()).isEqualTo(id.toString());
            assertThat(event.get("clientId").asString()).isEqualTo(CLIENT);
            assertThat(event.get("sourceAccountId").asString()).isEqualTo(treasury.toString());
            assertThat(event.get("destinationAccountId").asString()).isEqualTo(alice.toString());
            assertThat(event.get("amount").asLong()).isEqualTo(25);
            assertThat(event.get("currency").asString()).isEqualTo("USD");
        }
    }

    @Test
    void aRolledBackTransferIsNeverSent() {
        try (TopicProbe probe = probe()) {
            UUID rolledBack = requireNonNull(tx.execute(status -> {
                UUID transferId = pay(10);
                status.setRollbackOnly();
                return transferId;
            }));
            UUID committed = pay(20);

            assertThat(probe.awaitKey(committed.toString(), DELIVERY)).isPresent();
            assertThat(probe.recordsWithKey(rolledBack.toString())).isEmpty();
            assertThat(publicationsMentioning(rolledBack)).isZero();
        }
    }

    @Test
    void anEventThatFailedDuringABrokerOutageIsRedeliveredOnceItRecovers() {
        try (TopicProbe probe = probe()) {
            UUID id;
            kafka.getDockerClient().pauseContainerCmd(kafka.getContainerId()).exec();
            try {
                id = pay(30);
                await().atMost(DELIVERY)
                        .untilAsserted(() -> assertThat(statusOf(id)).isEqualTo("FAILED"));
            } finally {
                kafka.getDockerClient()
                        .unpauseContainerCmd(kafka.getContainerId())
                        .exec();
            }

            // A send that timed out can still land once the broker resumes, so arrival alone proves little: only a
            // redelivery that the broker acknowledges completes the publication.
            assertThat(probe.awaitKey(id.toString(), DELIVERY)).isPresent();
            await().atMost(DELIVERY)
                    .untilAsserted(() -> assertThat(statusOf(id)).isEqualTo("COMPLETED"));
        }
    }

    private UUID pay(long amount) {
        return transfers
                .create(CLIENT, UUID.randomUUID().toString(), new CreateTransfer(treasury, alice, amount, "USD", null))
                .transfer()
                .id();
    }

    private long publicationsMentioning(UUID transferId) {
        return jdbc.sql("""
                select (select count(*) from event_publication where serialized_event like :id)
                     + (select count(*) from event_publication_archive where serialized_event like :id)
                """)
                .param("id", "%" + transferId + "%")
                .query(Long.class)
                .single();
    }

    /** The publication's status, from the outbox or, once completed, its archive. */
    private String statusOf(UUID transferId) {
        return jdbc.sql("""
                select status from event_publication where serialized_event like :id
                union all
                select status from event_publication_archive where serialized_event like :id
                """)
                .param("id", "%" + transferId + "%")
                .query(String.class)
                .single();
    }

    private TopicProbe probe() {
        return new TopicProbe(kafka.getBootstrapServers(), TransferCompleted.TOPIC);
    }
}
