package io.github.crowbett.settle.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.crowbett.settle.ApiClient;
import io.github.crowbett.settle.ApiClients;
import io.github.crowbett.settle.IntegrationTest;
import io.github.crowbett.settle.account.AccountKind;
import io.github.crowbett.settle.account.AccountService;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.MessageListenerContainer;

/** One trace follows a transfer from the HTTP request, through the after-commit Kafka send, to the consumer. */
@IntegrationTest
class TracingTest {

    @Autowired
    ApiClients clients;

    @Autowired
    AccountService accounts;

    @Autowired
    InMemorySpanExporter spans;

    @Autowired
    KafkaListenerEndpointRegistry listeners;

    @Test
    void aTransfersTraceRunsFromTheRequestThroughKafkaToTheConsumer() {
        Ledger ledger = ledger();
        String traceId = ledger.transfer();

        awaitTraceEndingInTheConsumer(traceId);
    }

    @Test
    void everyTransferInAConsumedBatchKeepsItsOwnTrace() {
        Ledger ledger = ledger();
        MessageListenerContainer consumer = Objects.requireNonNull(listeners.getListenerContainer("daily-volume"));
        List<String> traceIds = new ArrayList<>();

        // While the consumer is paused the events queue up, so polls after the resume return several at once.
        consumer.pause();
        await().atMost(Duration.ofSeconds(30)).until(consumer::isContainerPaused);
        try {
            for (int i = 0; i < 4; i++) {
                traceIds.add(ledger.transfer());
            }
        } finally {
            consumer.resume();
        }

        traceIds.forEach(this::awaitTraceEndingInTheConsumer);
    }

    private void awaitTraceEndingInTheConsumer(String traceId) {
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(spans.getFinishedSpanItems())
                        .filteredOn(span -> span.getTraceId().equals(traceId))
                        .extracting(SpanData::getKind)
                        .contains(SpanKind.SERVER, SpanKind.PRODUCER, SpanKind.CONSUMER));
    }

    private Ledger ledger() {
        ApiClient client = clients.register("transfers:write");
        UUID treasury = accounts.open(client.id(), "treasury", "USD", AccountKind.SYSTEM)
                .id();
        UUID alice =
                accounts.open(client.id(), "alice", "USD", AccountKind.CUSTOMER).id();
        return new Ledger(client, treasury, alice);
    }

    private record Ledger(ApiClient client, UUID treasury, UUID alice) {

        /** Moves 5 USD in a request that starts a new trace, and returns the trace id. */
        String transfer() {
            String traceId = randomHex(16);
            assertThat(client.post("/api/v1/transfers")
                            .header("traceparent", "00-%s-%s-01".formatted(traceId, randomHex(8)))
                            .header("Idempotency-Key", UUID.randomUUID().toString())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"sourceAccountId": "%s", "destinationAccountId": "%s", "amount": 5, \
                                    "currency": "USD"}
                                    """.formatted(treasury, alice)))
                    .hasStatus(201);
            return traceId;
        }
    }

    private static String randomHex(int bytes) {
        byte[] random = new byte[bytes];
        ThreadLocalRandom.current().nextBytes(random);
        return HexFormat.of().formatHex(random);
    }
}
