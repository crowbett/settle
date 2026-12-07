package io.github.crowbett.settle.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.crowbett.settle.IntegrationTest;
import io.github.crowbett.settle.TestClock;
import io.github.crowbett.settle.TopicProbe;
import io.github.crowbett.settle.account.AccountKind;
import io.github.crowbett.settle.account.AccountService;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A pending transfer's life reaches Kafka in order on its own topic, and only money that moves reaches the transfer
 * topic: a post as {@link TransferCompleted} with the posted amount, a hold, void or expiry never.
 */
@IntegrationTest
class PendingTransferEventsTest {

    private static final String CLIENT = "pending-events-test";
    private static final Duration DELIVERY = Duration.ofSeconds(30);
    private static final Duration TIMEOUT = Duration.ofMinutes(5);

    @Autowired
    AccountService accounts;

    @Autowired
    TransferService transfers;

    @Autowired
    PendingTransferExpiry expiry;

    @Autowired
    TestClock clock;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    KafkaContainer kafka;

    UUID alice;
    UUID merchant;

    @BeforeEach
    void openAccounts() {
        UUID treasury =
                accounts.open(CLIENT, "treasury", "USD", AccountKind.SYSTEM).id();
        alice = accounts.open(CLIENT, "alice", "USD", AccountKind.CUSTOMER).id();
        merchant =
                accounts.open(CLIENT, "merchant", "USD", AccountKind.CUSTOMER).id();
        transfers.create(CLIENT, key(), new CreateTransfer(treasury, alice, 10_000, "USD", null));
    }

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    @Test
    void aPostedPendingTransferPublishesItsLifeInOrderAndTheMoneyThatMoved() {
        TransferView pending = hold(1_000);
        TransferView posted = transfers.post(CLIENT, key(), pending.id(), 600L).transfer();

        List<JsonNode> life = lifeOf(pending, 2);
        assertThat(life).extracting(e -> e.get("type").asString()).containsExactly("CREATED", "POSTED");
        assertThat(life.get(0).get("amount").asLong()).isEqualTo(1_000);
        assertThat(life.get(0).get("expiresAt").asString()).isNotBlank();
        assertThat(life.get(1).get("transferId").asString())
                .isEqualTo(posted.id().toString());
        assertThat(life.get(1).get("amount").asLong()).isEqualTo(600);
        assertThat(life.get(1).get("pendingAmount").asLong()).isEqualTo(1_000);

        try (TopicProbe completed = new TopicProbe(kafka.getBootstrapServers(), TransferCompleted.TOPIC)) {
            JsonNode moved = json.readTree(completed
                    .awaitKey(posted.id().toString(), DELIVERY)
                    .orElseThrow()
                    .value());
            assertThat(moved.get("amount").asLong()).isEqualTo(600);
            assertThat(moved.get("pendingId").asString()).isEqualTo(pending.id().toString());
        }
        assertThat(completedPublicationsMentioning(posted.id()))
                .as("the post moved money")
                .isOne();
        assertThat(completedPublicationsMentioning(pending.id()))
                .as("the hold itself moved no money")
                .isZero();
    }

    @Test
    void aVoidedPendingTransferPublishesItsLifeAndNoMovedMoney() {
        TransferView pending = hold(300);
        TransferView voided = transfers.voidPending(CLIENT, key(), pending.id()).transfer();

        List<JsonNode> life = lifeOf(pending, 2);
        assertThat(life).extracting(e -> e.get("type").asString()).containsExactly("CREATED", "VOIDED");
        assertThat(life.get(1).get("amount").asLong()).isEqualTo(300);
        assertThat(completedPublicationsMentioning(voided.id())).isZero();
    }

    @Test
    void anExpiredPendingTransferPublishesItsLifeAndNoMovedMoney() {
        TransferView pending = hold(200);
        clock.advance(TIMEOUT);
        expiry.expireDue();

        List<JsonNode> life = lifeOf(pending, 2);
        assertThat(life).extracting(e -> e.get("type").asString()).containsExactly("CREATED", "EXPIRED");
        assertThat(completedPublicationsMentioning(pending.id())).isZero();
    }

    @Test
    void anImmediateTransferPublishesNoPendingEventsAndAnEmptyPendingId() {
        UUID id = transfers
                .create(CLIENT, key(), new CreateTransfer(alice, merchant, 5, "USD", null))
                .transfer()
                .id();

        try (TopicProbe completed = new TopicProbe(kafka.getBootstrapServers(), TransferCompleted.TOPIC)) {
            ConsumerRecord<String, String> record =
                    completed.awaitKey(id.toString(), DELIVERY).orElseThrow();
            assertThat(json.readTree(record.value()).get("pendingId").isNull()).isTrue();
        }
        assertThat(pendingPublicationsMentioning(id)).isZero();
    }

    /** Waits for {@code count} events keyed by the pending transfer and returns them in partition order. */
    private List<JsonNode> lifeOf(TransferView pending, int count) {
        String key = pending.id().toString();
        try (TopicProbe probe = new TopicProbe(kafka.getBootstrapServers(), PendingTransferEvent.TOPIC)) {
            await().atMost(DELIVERY).untilAsserted(() -> {
                probe.awaitKey(key, Duration.ofMillis(500));
                assertThat(probe.recordsWithKey(key)).hasSizeGreaterThanOrEqualTo(count);
            });
            return probe.recordsWithKey(key).stream()
                    .map(r -> json.readTree(r.value()))
                    .toList();
        }
    }

    /** {@link TransferCompleted} publications for this transfer itself; a post also names its pending transfer. */
    private long completedPublicationsMentioning(UUID transferId) {
        return publications(TransferCompleted.class.getName(), "%\"transferId\":\"" + transferId + "\"%");
    }

    private long pendingPublicationsMentioning(UUID id) {
        return publications(PendingTransferEvent.class.getName() + "%", "%" + id + "%");
    }

    /** Outbox rows, pending or archived, for events of this type whose payload matches {@code pattern}. */
    private long publications(String eventType, String pattern) {
        return jdbc.sql("""
                select (select count(*) from event_publication where event_type like :type and serialized_event like :id)
                     + (select count(*) from event_publication_archive
                        where event_type like :type and serialized_event like :id)
                """)
                .param("type", eventType)
                .param("id", pattern)
                .query(Long.class)
                .single();
    }

    private TransferView hold(long amount) {
        return transfers
                .create(CLIENT, key(), CreateTransfer.pending(alice, merchant, amount, "USD", null, TIMEOUT))
                .transfer();
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }
}
