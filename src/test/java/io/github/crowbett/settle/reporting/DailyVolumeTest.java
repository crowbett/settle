package io.github.crowbett.settle.reporting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.crowbett.settle.ApiClient;
import io.github.crowbett.settle.ApiClients;
import io.github.crowbett.settle.IntegrationTest;
import io.github.crowbett.settle.TopicProbe;
import io.github.crowbett.settle.account.AccountKind;
import io.github.crowbett.settle.account.AccountService;
import io.github.crowbett.settle.transfer.CreateTransfer;
import io.github.crowbett.settle.transfer.TransferCompleted;
import io.github.crowbett.settle.transfer.TransferService;
import io.github.crowbett.settle.transfer.TransferView;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.json.JsonMapper;

/** The daily volume read model counts every transfer exactly once, however often Kafka delivers its event. */
@IntegrationTest
class DailyVolumeTest {

    private static final Duration DELIVERY = Duration.ofSeconds(30);
    /** Hand-made events each get a day of their own, so their rows cannot collide with any other test's. */
    private static final AtomicLong DAYS = new AtomicLong();

    record Volume(long transferCount, long amount) {}

    @Autowired
    AccountService accounts;

    @Autowired
    TransferService transfers;

    @Autowired
    DailyVolumeProjection projection;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    KafkaContainer kafka;

    @Autowired
    ApiClients clients;

    @Test
    void aCompletedTransferIsCountedOnTheDayItCompleted() {
        // No other test moves CHF, so today's CHF row belongs to this test.
        String client = "volume-test";
        UUID treasury =
                accounts.open(client, "treasury", "CHF", AccountKind.SYSTEM).id();
        UUID alice = accounts.open(client, "alice", "CHF", AccountKind.CUSTOMER).id();

        TransferView transfer = transfers
                .create(client, UUID.randomUUID().toString(), new CreateTransfer(treasury, alice, 700, "CHF", null))
                .transfer();

        LocalDate day = LocalDate.ofInstant(transfer.createdAt(), ZoneOffset.UTC);
        await().atMost(DELIVERY)
                .untilAsserted(() -> assertThat(volume(day, "CHF")).hasValue(new Volume(1, 700)));
    }

    @Test
    void adminsReadTheDailyVolumeAndOtherClientsCannot() {
        TransferCompleted event = eventOn(uniqueDay(), 42);
        projection.on(event);
        ApiClient admin = clients.register("admin");
        ApiClient customer = clients.register("accounts:read", "accounts:write", "transfers:write");

        assertThat(admin.get("/api/v1/reports/daily-volume?day={day}", day(event)))
                .hasStatusOk()
                .bodyJson()
                .isLenientlyEqualTo("""
                        {"day": "%s", "currencies": [{"currency": "USD", "transferCount": 1, "amount": 42}]}
                        """.formatted(day(event)));
        assertThat(customer.get("/api/v1/reports/daily-volume?day={day}", day(event)))
                .hasStatus(403);
    }

    @Test
    void aRedeliveredEventIsCountedOnce() throws Exception {
        TransferCompleted event = eventOn(uniqueDay(), 5);
        TransferCompleted marker = eventOn(uniqueDay(), 1);
        String key = event.transferId().toString();

        try (KafkaProducer<String, String> producer = producer()) {
            // Same key, same partition: once the marker is counted, both copies before it have been consumed.
            for (TransferCompleted record : List.of(event, event, marker)) {
                producer.send(new ProducerRecord<>(TransferCompleted.TOPIC, key, json.writeValueAsString(record)))
                        .get();
            }
        }

        await().atMost(DELIVERY)
                .untilAsserted(() -> assertThat(volume(day(marker), "USD")).isPresent());
        assertThat(volume(day(event), "USD")).hasValue(new Volume(1, 5));
    }

    @Test
    void concurrentDeliveriesOfOneEventAreCountedOnce() {
        TransferCompleted event = eventOn(uniqueDay(), 9);
        int consumers = 8;
        CountDownLatch start = new CountDownLatch(1);

        try (ExecutorService pool = Executors.newFixedThreadPool(consumers)) {
            List<CompletableFuture<Void>> deliveries = IntStream.range(0, consumers)
                    .mapToObj(i -> CompletableFuture.runAsync(
                            () -> {
                                awaitQuietly(start);
                                projection.on(event);
                            },
                            pool))
                    .toList();
            start.countDown();
            deliveries.forEach(CompletableFuture::join);
        }

        assertThat(volume(day(event), "USD")).hasValue(new Volume(1, 9));
    }

    @Test
    void anUnreadableRecordIsParkedOnTheDeadLetterTopic() throws Exception {
        String key = "unreadable-" + UUID.randomUUID();

        try (TopicProbe deadLetters = new TopicProbe(kafka.getBootstrapServers(), TransferCompleted.TOPIC + "-dlt");
                KafkaProducer<String, String> producer = producer()) {
            producer.send(new ProducerRecord<>(TransferCompleted.TOPIC, key, "not json"))
                    .get();

            assertThat(deadLetters.awaitKey(key, DELIVERY))
                    .hasValueSatisfying(record -> assertThat(record.value()).isEqualTo("not json"));
        }
    }

    private Optional<Volume> volume(LocalDate day, String currency) {
        return jdbc.sql("select transfer_count, amount from daily_volume where day = :day and currency = :currency")
                .param("day", day)
                .param("currency", currency)
                .query(Volume.class)
                .optional();
    }

    private static TransferCompleted eventOn(LocalDate day, long amount) {
        Instant at = day.atTime(12, 0).toInstant(ZoneOffset.UTC);
        return new TransferCompleted(
                UUID.randomUUID(), "volume-test", UUID.randomUUID(), UUID.randomUUID(), amount, "USD", at);
    }

    private static LocalDate uniqueDay() {
        return LocalDate.of(2000, 1, 1).plusDays(DAYS.getAndIncrement());
    }

    private static LocalDate day(TransferCompleted event) {
        return LocalDate.ofInstant(event.completedAt(), ZoneOffset.UTC);
    }

    private KafkaProducer<String, String> producer() {
        return new KafkaProducer<>(
                Map.of(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers()),
                new StringSerializer(),
                new StringSerializer());
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
