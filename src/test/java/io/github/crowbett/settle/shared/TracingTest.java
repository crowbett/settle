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
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

/** One trace follows a transfer from the HTTP request, through the after-commit Kafka send, to the consumer. */
@IntegrationTest
class TracingTest {

    @Autowired
    ApiClients clients;

    @Autowired
    AccountService accounts;

    @Autowired
    InMemorySpanExporter spans;

    @Test
    void aTransfersTraceRunsFromTheRequestThroughKafkaToTheConsumer() {
        ApiClient client = clients.register("transfers:write");
        UUID treasury = accounts.open(client.id(), "treasury", "USD", AccountKind.SYSTEM)
                .id();
        UUID alice =
                accounts.open(client.id(), "alice", "USD", AccountKind.CUSTOMER).id();
        String traceId = randomHex(16);

        assertThat(client.post("/api/v1/transfers")
                        .header("traceparent", "00-%s-%s-01".formatted(traceId, randomHex(8)))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sourceAccountId": "%s", "destinationAccountId": "%s", "amount": 5, "currency": "USD"}
                                """.formatted(treasury, alice)))
                .hasStatus(201);

        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(spans.getFinishedSpanItems())
                        .filteredOn(span -> span.getTraceId().equals(traceId))
                        .extracting(SpanData::getKind)
                        .contains(SpanKind.SERVER, SpanKind.PRODUCER, SpanKind.CONSUMER));
    }

    private static String randomHex(int bytes) {
        byte[] random = new byte[bytes];
        ThreadLocalRandom.current().nextBytes(random);
        return HexFormat.of().formatHex(random);
    }
}
